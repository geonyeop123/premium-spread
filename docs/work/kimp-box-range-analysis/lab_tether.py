"""테더 기준 김프: 업비트 KRW-USDT 1분(2024-12~).
테더 프리미엄 = USDT원화가 / 공식환율 − 1.  테더 김프 = 업비트 BTC / (Binance 선물 × USDT원화가) − 1.
신호만 바꿔(공식 환율 김프 vs 테더 김프) 같은 박스 규칙의 성과 비교. 손익 계산은 공식 환율 기준 실계좌 그대로.
출력: lab_tether_results.json
"""
import json, os, sys
import numpy as np, pandas as pd
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, run_rule, evaluate, _npy

HERE = os.path.dirname(os.path.abspath(__file__))
venue = os.environ.get("LAB_VENUE", "upbit")
kfile = f"{D}/min/upbit_KRW-BTC.npy" if venue == "upbit" else f"{D}/min/bithumb.npy"
ufile = f"{D}/min/{'upbit' if venue == 'upbit' else 'bithumb'}_KRW-USDT.npy"
m = Market(kfile, f"{D}/min/binance_fut.npy", fx="minute")
usdt = _npy(ufile)
u = usdt.reindex(m.df.index, method="ffill").values
ok = ~np.isnan(u)
R = {"venue": venue, "usdt_period": [str(usdt.index[0]), str(usdt.index[-1])]}
tp = (u / m.FX - 1) * 100
R["tether_premium"] = {q: float(np.nanquantile(tp[ok], q / 100)) for q in (1, 5, 25, 50, 75, 95, 99)}
pt = (m.K / (m.F * u) - 1) * 100
R["corr_kimp_tether"] = float(np.corrcoef(m.P[ok], tp[ok])[0, 1])
R["kimp_dist_same_period"] = {q: float(np.quantile(m.P[ok], q / 100)) for q in (5, 50, 95)}
R["tether_kimp_dist"] = {q: float(np.quantile(pt[ok], q / 100)) for q in (5, 50, 95)}
# 박스 규칙: 신호 계열만 교체. 기간 = USDT 시작 + 30일 이후 ~ 끝
start = int(np.searchsorted(m.T, usdt.index[0].to_datetime64())) + 1440 * 31; end = len(m.P) - 1
res = []
P_official = m.P.copy()
for sig_name, series in (("공식 환율 김프", P_official), ("테더 김프", np.where(ok, pt, np.nan))):
    m.P = series; m._q = {}
    for N, lo, hi in ((30, .3, .7), (30, .3, .8), (21, .3, .8)):
        m.box_many(N, [lo, hi]); e, x = m.box(N, lo), m.box(N, hi)
        en = (m.P < e) & ~np.isnan(e); ex = m.P >= x
        m.P = P_official                                       # 손익은 공식 환율 기준(pnl 은 K,F,FX 사용 — P 는 신호에만 쓰임)
        for cost in (0.12, 0.3):
            r = evaluate(m, run_rule(m, en, ex, start, end, cost=cost), start, end, 6); r.pop("curve", None)
            res.append({"signal": sig_name, "N": N, "lo": lo, "hi": hi, "cost": cost, **r})
        m.P = series
m.P = P_official
R["box"] = res
json.dump(R, open(f"{HERE}/lab_tether_{venue}_results.json", "w"), ensure_ascii=False, indent=1, default=float)
print("USDT 기간", R["usdt_period"]); print("테더 프리미엄 분포(%)", {k: round(v, 2) for k, v in R["tether_premium"].items()})
print("김프(공식) vs 테더 프리미엄 상관", round(R["corr_kimp_tether"], 3))
print("같은 기간 공식 김프", {k: round(v, 2) for k, v in R["kimp_dist_same_period"].items()}, "테더 김프", {k: round(v, 2) for k, v in R["tether_kimp_dist"].items()})
for r in res:
    print(f"{r['signal']:<10} {r['N']}일 P{int(r['lo']*100)}→P{int(r['hi']*100)} 비용{r['cost']}: 실계좌 {r['real']:.1f}% 헤지 {r['hedged']:.1f}% (연 {r['per_year']:.0f}회, MDD {r['mdd_real']:.1f})")
