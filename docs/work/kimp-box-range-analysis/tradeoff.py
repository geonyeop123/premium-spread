"""최소 이익 조건에서 왕복(거래) 횟수가 가장 많은 진입선·정리선 조합 찾기.

분 단위 김프(B: 직전 1시간 환율), 기준선 = 직전 N일 분 단위 분위수(매일 KST 00:00 갱신),
신호 다음 분 체결, 최대 보유 60일. 손익: 앱 공식 + 펀딩 − 비용, 헤지(환율 제외)·실계좌(1배) 둘 다.
출력: tradeoff_results.json
"""
import itertools, json, os
import numpy as np, pandas as pd

HERE = os.path.dirname(os.path.abspath(__file__))
D = os.environ.get("KIMP_DATA_DIR", HERE + "/data")
COST, TIMEOUT_D = 0.3, 60
def npy(n):
    a = np.load(f"{D}/min/{n}.npy"); s = pd.Series(a[:, 1], index=pd.to_datetime(a[:, 0].astype(np.int64), unit="s", utc=True))
    return s[~s.index.duplicated()].sort_index()
kr, fu = npy("bithumb"), npy("binance_fut")
fxh = pd.Series({pd.Timestamp(t, tz="UTC") + pd.Timedelta(hours=1): p for t, p in json.load(open(f"{D}/fx_hourly.json"))}).sort_index()
fxh = fxh[(fxh >= 800) & (fxh <= 2500)]; fxh = fxh[~fxh.index.duplicated()]
fund = pd.Series({pd.Timestamp(t, unit="s", tz="UTC"): r for t, r in json.load(open(f"{D}/funding.json"))}).sort_index().cumsum()
df = pd.concat({"kr": kr, "fu": fu}, axis=1, join="inner"); df = df[df.index >= fxh.index[0]]
i = fxh.index.searchsorted(df.index, side="right") - 1
df["fx"] = fxh.values[i]; df = df[(df.index - fxh.index[i]).total_seconds() / 3600 <= 72]
df["p"] = (df.kr / (df.fu * df.fx) - 1) * 100
fi = fund.index.searchsorted(df.index, side="right") - 1
df["cf"] = np.where(fi >= 0, fund.values[np.clip(fi, 0, None)], 0.0)
K, F, FX, CF, P = (df[c].values for c in ("kr", "fu", "fx", "cf", "p"))
T = df.index.values
dayv = ((df.index + pd.Timedelta(hours=9)).normalize()).tz_localize(None).values
days = np.unique(dayv); st = np.append(np.searchsorted(dayv, days), len(P)); dpos = np.searchsorted(days, dayv)

QS = [.05, .10, .20, .30, .40, .50, .60, .70, .80, .90, .95]
TH = {}
for N in (60, 90, 180):
    a = np.full((len(days), len(QS)), np.nan)
    for d in range(N, len(days)):
        a[d] = np.quantile(P[st[d - N]:st[d]], QS)
    TH[N] = a

def backtest(N, lo, hi, start, end):
    e = TH[N][:, QS.index(lo)][dpos]; x = TH[N][:, QS.index(hi)][dpos]
    ent = np.flatnonzero((P < e) & ~np.isnan(e)); ext = np.flatnonzero(P >= x)
    out, i0 = [], start
    tmo = np.timedelta64(TIMEOUT_D * 1440, "m")
    while True:
        k = np.searchsorted(ent, i0)
        if k >= len(ent) or ent[k] >= end - 2: break
        ei = ent[k] + 1
        m = np.searchsorted(ext, ei); xs = ext[m] if m < len(ext) else len(P) - 2
        to = np.searchsorted(T, T[ei] + tmo); hit = True
        if to <= xs: xs, hit = min(to, len(P) - 2), False
        if xs >= len(P) - 2: break                                    # 끝나지 않은 거래는 세지 않음
        xj = xs + 1
        gross = ((K[xj] - K[ei]) + (F[ei] - F[xj]) * FX[xj]) / K[ei] * 100
        fxt = F[ei] * (FX[xj] - FX[ei]) / K[ei] * 100
        fnd = (CF[xj] - CF[ei]) * F[ei] * FX[ei] / K[ei] * 100
        out.append((gross - fxt + fnd - COST, gross + fxt + fnd - COST, hit, (T[xj] - T[ei]) / np.timedelta64(1, "D")))
        i0 = xj + 1
    return out

def seg(y0, y1):
    return int(np.searchsorted(T, np.datetime64(f"{y0}-01-01T00:00"))), int(np.searchsorted(T, np.datetime64(f"{y1}-01-01T00:00")))
PERIODS = {"2023~": seg(2023, 2027), "2020~2022": seg(2020, 2023)}
res = []
for N, lo, hi in itertools.product((60, 90, 180), (.05, .10, .20, .30, .40), (.50, .60, .70, .80, .90, .95)):
    if lo >= hi: continue
    r = {"N": N, "lo": lo, "hi": hi}
    for name, (a, b) in PERIODS.items():
        a = max(a, st[N])
        yrs = (T[min(b, len(T)) - 1] - T[a]) / np.timedelta64(365, "D")
        t = backtest(N, lo, hi, a, b)
        if not t:
            r[name] = {"n": 0}; continue
        ex = np.array([x[0] for x in t]); rl = np.array([x[1] for x in t])
        r[name] = {"n": len(t), "per_year": len(t) / yrs, "hits": int(sum(x[2] for x in t)), "hits_per_year": sum(x[2] for x in t) / yrs,
                   "avg_days": float(np.mean([x[3] for x in t])), "net_mean": float(ex.mean()), "net_med": float(np.median(ex)),
                   "win": float((ex > 0).mean()), "worst": float(ex.min()), "annual": float(ex.sum() / yrs),
                   "real_mean": float(rl.mean()), "real_annual": float(rl.sum() / yrs), "real_worst": float(rl.min())}
    res.append(r)

def frontier(period, mins=(0.0, 0.2, 0.5, 1.0, 1.5)):
    out = {}
    for m in mins:
        ok = [r for r in res if r[period].get("n", 0) >= 8 and r[period]["net_mean"] >= m]
        ok.sort(key=lambda r: (r[period]["per_year"], r[period]["annual"]), reverse=True)
        out[m] = [{"N": r["N"], "lo": r["lo"], "hi": r["hi"], **{k: r[period][k] for k in ("per_year", "net_mean", "net_med", "win", "annual", "real_annual", "worst", "avg_days")},
                   "other": {k: r["2020~2022" if period == "2023~" else "2023~"].get(k) for k in ("per_year", "net_mean", "annual")}} for r in ok[:3]]
    return out
# 현재 기준선
cur = {N: dict(zip([f"P{int(q*100)}" for q in QS], [round(float(v), 3) for v in TH[N][-1]])) for N in TH}
out = {"cost": COST, "timeout_days": TIMEOUT_D, "data_end": str(df.index[-1]), "frontier_2023": frontier("2023~"), "frontier_2020": frontier("2020~2022"),
       "all": res, "current_lines": cur}
json.dump(out, open(f"{HERE}/tradeoff_results.json", "w"), ensure_ascii=False, indent=1, default=float)
for m, rows in out["frontier_2023"].items():
    print(f"[2023~] 거래당 평균 순이익 ≥ {m}%p")
    for r in rows:
        print(f"   {r['N']}일 P{int(r['lo']*100)}→P{int(r['hi']*100)}: 연 {r['per_year']:.1f}회, 거래당 {r['net_mean']:.2f}%p(중앙 {r['net_med']:.2f}), 승률 {r['win']*100:.0f}%, 연 합계 {r['annual']:.1f}% / 실계좌 {r['real_annual']:.1f}%, 보유 {r['avg_days']:.1f}일 | 2020~22: 연 {r['other']['per_year']:.1f}회, 거래당 {r['other']['net_mean']:.2f}, 연 {r['other']['annual']:.1f}%")
print("S2 비교", [ {k: (round(v,2) if isinstance(v,float) else v) for k, v in r['2023~'].items()} for r in res if r['N']==90 and r['lo']==.2 and r['hi']==.9])
