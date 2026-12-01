"""수동 vs 자동 운용 · 레버리지 2~6배(3배 vs 4배 중심) 비교. 자본 1억 원 기준.

자동: 분 단위 신호, 다음 분 체결, 95% 정리 시 양쪽 동시 정리 (lab.run_rule 그대로).
수동: 하루 정해진 확인 시각(KST)에만 신호를 보고 그 다음 분에 체결.
  95% 정리는 Binance 예약 손절(stop-market)로만 실행 → 선물은 그 분에 정리, 빗썸 현물은 다음 확인 시각에 매도
  (그 사이 현물 Long 이 헤지 없이 남는다). 시간 초과(60일)도 다음 확인 시각.
  check4 = 09·13·18·23시, check2 = 09·21시.
손익(빗썸 매수금액 대비 %): app = ((K_exit − K0) + (F0 − F_fut_exit)·FX_fut_exit)/K0, + 증거금 환율 fxt/L, + 펀딩(선물 정리 시점까지), − 비용.
지표: 자본 대비 연 %, 1억 원 연 수익금, 일별 평가 MDD, 최악 거래, 95% 정리 횟수, 정리 뒤 미헤지 구간의 최악 손익, 샤프, 칼마.
출력: lab_manual_results.json
"""
import json, os, sys
import numpy as np, pandas as pd
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, run_rule, evaluate

HERE = os.path.dirname(os.path.abspath(__file__))
CAP = 100_000_000
LS = (2, 3, 4, 5, 6)
CHECKS = {"check4": (9, 13, 18, 23), "check2": (9, 21)}

def risk(curve, ann):
    c = np.asarray(curve, float); peak = np.maximum.accumulate(np.maximum(c, 0)); mdd = float((c - peak).min())
    d = np.diff(np.concatenate([[0.0], c]))
    return mdd, float(d.mean() / d.std() * np.sqrt(365)) if d.std() > 0 else 0.0, float(ann / abs(mdd)) if mdd < 0 else 99.0

def manual(m, en, ex, chk, start, end, L, cost, timeout_d=60):
    K, F, FX, CF, T = m.K, m.F, m.FX, m.CF, m.T
    stop_r = 0.95 * (1 / L - 0.005)
    ent = np.flatnonzero(en & chk); ext = np.flatnonzero(ex & chk); cks = np.flatnonzero(chk)
    nxt = lambda i: cks[min(np.searchsorted(cks, i), len(cks) - 1)]
    out, i0, n = [], start, len(m.P)
    while True:
        k = np.searchsorted(ent, i0)
        if k >= len(ent) or ent[k] >= end - 2: break
        ei = ent[k] + 1
        mm = np.searchsorted(ext, ei); xs = ext[mm] if mm < len(ext) else end - 2
        to = np.searchsorted(T, T[ei] + np.timedelta64(timeout_d, "D"))
        why = "target"
        if to < xs: xs, why = nxt(to), "timeout"
        r = F[ei:xs + 1] / F[ei] - 1; h = np.flatnonzero(r >= stop_r)
        if len(h):
            fi = ei + h[0]; kj = min(nxt(fi + 1) + 1, n - 1); why = "stop"
        else:
            fi = kj = min(xs + 1, n - 1)
        app = ((K[kj] - K[ei]) + (F[ei] - F[fi]) * FX[fi]) / K[ei] * 100
        fxt = F[ei] * (FX[kj] - FX[ei]) / K[ei] * 100
        fnd = (CF[fi] - CF[ei]) * F[ei] * FX[ei] / K[ei] * 100
        gap = ((K[kj] - K[fi]) / K[ei] * 100) if why == "stop" else 0.0   # 선물 정리 뒤 현물만 남은 구간의 손익
        out.append({"ei": int(ei), "xj": int(kj), "why": why, "real": app + fxt / L + fnd - cost, "hedged": app + fnd - cost, "gap": gap})
        i0 = kj + 1
    return out

def summarize(m, tr, a, end, L, mode, coin, cost, period):
    r = evaluate(m, tr, a, end, L)
    mdd, sh, cal = risk(r["curve"], r["real"])
    gaps = [t.get("gap", 0.0) for t in tr if t["why"] == "stop"]
    return {"coin": coin, "mode": mode, "L": L, "cost": cost, "period": period, "n_year": r["per_year"], "ret_cap": r["real"],
            "profit_won": CAP * r["real"] / 100, "notional_won": CAP * L / (L + 1), "mdd": mdd, "mdd_won": CAP * mdd / 100,
            "worst_won": CAP * r["worst_real"] / 100, "stops": r["stops"], "sharpe": sh, "calmar": cal,
            "worst_gap_won": (CAP * L / (L + 1) * min(gaps) / 100) if gaps else 0.0,
            "stop_dist": 0.95 * (1 / L - 0.005) * 100, "liq_dist": (1 / L - 0.005) * 100}

out = []
for coin, (k, f, s, N) in {"BTC": (f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy", "BTCUSDT", 30),
                           "XRP": (f"{D}/min/bithumb_KRW-XRP.npy", f"{D}/min/binfut_XRPUSDT.npy", "XRPUSDT", 60)}.items():
    m = Market(k, f, fund_symbol=s, fx="minute")
    m.box_many(N, [.3, .8]); e, x = m.box(N, .3), m.box(N, .8)
    en, ex = (m.P < e) & ~np.isnan(e), m.P >= x
    kst = pd.DatetimeIndex(m.T) + pd.Timedelta(hours=9)
    hh, mi = kst.hour.values, kst.minute.values
    chk = {name: (mi == 0) & np.isin(hh, hs) for name, hs in CHECKS.items()}
    end = len(m.P) - 1
    for period, a in (("2023~", m.idx("2023-01-01")), ("2025~", m.idx("2025-01-01"))):
        for L in LS:
            for cost in (0.12, 0.2, 0.3):
                out.append(summarize(m, run_rule(m, en, ex, a, end, L=L, cost=cost), a, end, L, "auto", coin, cost, period))
                for name in CHECKS:
                    out.append(summarize(m, manual(m, en, ex, chk[name], a, end, L, cost), a, end, L, name, coin, cost, period))
json.dump(out, open(f"{HERE}/lab_manual_results.json", "w"), ensure_ascii=False, indent=1, default=float)
M = {"auto": "자동(1분)", "check4": "수동 하루4회", "check2": "수동 하루2회"}
for coin in ("BTC", "XRP"):
    for period in ("2023~", "2025~"):
        print(f"\n=== {coin} {period} (1억 원) ===")
        print("운용          L 비용  연수익금  자본%  MDD(만)  최악(만)  95%정리  정리후미헤지최악(만) 샤프 칼마 연거래")
        for r in out:
            if r["coin"] == coin and r["period"] == period and r["L"] in (3, 4, 6) and r["cost"] in (0.12, 0.3):
                print(f"{M[r['mode']]:10s} {r['L']} {r['cost']:.2f} {r['profit_won']/1e4:7.0f}만 {r['ret_cap']:5.1f} {r['mdd_won']/1e4:7.0f} {r['worst_won']/1e4:7.0f} {r['stops']:5d} {r['worst_gap_won']/1e4:10.0f} {r['sharpe']:5.1f} {r['calmar']:4.1f} {r['n_year']:4.0f}")
