"""레버리지(선물 Short 1·3·6배)별 자본 대비 수익률과 강제청산 근접 거래 수.

tradeoff.py 의 백테스트(분 단위 박스, 매일 갱신, 다음 분 체결, 최대 60일)를 사본 폴더에서 재사용한다.
- 필요 자본 = 한국 진입금 × (1 + 1/L)
- 실계좌 손익 = 앱 공식(한국 측 환율 포함) + USDT 증거금 재평가(환율 항 / L) + 펀딩 − 비용
- 강제청산 근접: 보유 중 Binance 선물 최고가가 진입가 대비 +1/L − 0.5%(유지증거금 근사) 이상 (격리 마진 가정)
출력: leverage_results.json
"""
import contextlib, io, json, os, runpy, shutil, tempfile
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
tmp = tempfile.mkdtemp(); shutil.copy(f"{HERE}/tradeoff.py", tmp)
with contextlib.redirect_stdout(io.StringIO()):
    G = runpy.run_path(f"{tmp}/tradeoff.py")
shutil.rmtree(tmp)
TH, QS, P, K, F, FX, CF, T, dpos, st = (G[k] for k in ("TH", "QS", "P", "K", "F", "FX", "CF", "T", "dpos", "st"))
COST = 0.3

def trades(N, lo, hi, start, end, timeout_d=60):
    e = TH[N][:, QS.index(lo)][dpos]; x = TH[N][:, QS.index(hi)][dpos]
    ent = np.flatnonzero((P < e) & ~np.isnan(e)); ext = np.flatnonzero(P >= x)
    out, i0, tmo = [], start, np.timedelta64(timeout_d * 1440, "m")
    while True:
        k = np.searchsorted(ent, i0)
        if k >= len(ent) or ent[k] >= end - 2: break
        ei = ent[k] + 1
        m = np.searchsorted(ext, ei); xs = ext[m] if m < len(ext) else len(P) - 2
        to = np.searchsorted(T, T[ei] + tmo)
        if to <= xs: xs = min(to, len(P) - 2)
        if xs >= len(P) - 2: break
        xj = xs + 1
        app = ((K[xj] - K[ei]) + (F[ei] - F[xj]) * FX[xj]) / K[ei] * 100
        fxt = F[ei] * (FX[xj] - FX[ei]) / K[ei] * 100
        fnd = (CF[xj] - CF[ei]) * F[ei] * FX[ei] / K[ei] * 100
        rally = F[ei:xj + 1].max() / F[ei] - 1
        out.append((app - fxt + fnd - COST, app + fnd - COST, fxt, rally * 100))
        i0 = xj + 1
    return out

a = int(np.searchsorted(T, np.datetime64("2023-01-01T00:00"))); yrs = (T[-1] - T[a]) / np.timedelta64(365, "D")
CANDS = [(90, .30, .80), (60, .20, .80), (60, .30, .70), (90, .20, .90), (90, .40, .60)]
res = []
for N, lo, hi in CANDS:
    t = trades(N, lo, hi, max(a, st[N]), len(P))
    hedged = np.array([x[0] for x in t]); app = np.array([x[1] for x in t]); fxt = np.array([x[2] for x in t]); rally = np.array([x[3] for x in t])
    r = {"N": N, "lo": lo, "hi": hi, "n": len(t), "per_year": len(t) / yrs, "rally_max": float(rally.max()), "rally_p90": float(np.quantile(rally, .9))}
    for L in (1, 3, 6):
        cap = 1 + 1 / L
        real = app + fxt / L
        thr = (1 / L - 0.005) * 100
        r[f"L{L}"] = {"capital_x": cap, "hedged_on_capital": float(hedged.sum() / yrs / cap), "real_on_capital": float(real.sum() / yrs / cap),
                      "real_worst_on_capital": float(real.min() / cap), "liq_threshold_pct": thr, "liq_trades": int((rally >= thr).sum()),
                      "liq_trades_share": float((rally >= thr).mean())}
    res.append(r)
json.dump({"cost": COST, "period_from": "2023-01-01", "years": float(yrs), "results": res}, open(f"{HERE}/leverage_results.json", "w"), ensure_ascii=False, indent=1)
for r in res:
    print(f"{r['N']}일 P{int(r['lo']*100)}→P{int(r['hi']*100)}  연 {r['per_year']:.1f}회  보유 중 BTC 최대 상승 {r['rally_max']:.1f}% (상위10% {r['rally_p90']:.1f}%)")
    for L in (1, 3, 6):
        v = r[f"L{L}"]
        print(f"   {L}배: 자본 {v['capital_x']:.2f}배 | 자본 대비 연 헤지 {v['hedged_on_capital']:.1f}% · 실계좌 {v['real_on_capital']:.1f}% (최악 거래 {v['real_worst_on_capital']:.2f}%) | 강제청산선 +{v['liq_threshold_pct']:.1f}% 넘은 거래 {v['liq_trades']}/{r['n']}")
