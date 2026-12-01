"""최종 후보 연도별 성과 + 손익 곡선 (6배, 95% 정리, 다음 분 체결, 실계좌, 자본 대비).
후보: BTC 30일 P30→P80 / XRP 60일 P30→P80 / XRP 30일 P30→P70 / ETH 30일 P30→P70 (Bithumb vs Binance 선물)
출력: lab_final_results.json
"""
import json, os, sys
import numpy as np, pandas as pd
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, run_rule, evaluate

HERE = os.path.dirname(os.path.abspath(__file__))
C = {"BTC": (f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy", "BTCUSDT"),
     "XRP": (f"{D}/min/bithumb_KRW-XRP.npy", f"{D}/min/binfut_XRPUSDT.npy", "XRPUSDT"),
     "ETH": (f"{D}/min/bithumb_KRW-ETH.npy", f"{D}/min/binfut_ETHUSDT.npy", "ETHUSDT")}
CANDS = [("BTC", 30, .3, .8), ("XRP", 60, .3, .8), ("XRP", 30, .3, .7), ("ETH", 30, .3, .7)]
M = {c: Market(*C[c][:2], fund_symbol=C[c][2]) for c in {x[0] for x in CANDS}}
out = []
for coin, N, lo, hi in CANDS:
    m = M[coin]; m.box_many(N, [lo, hi]); e, x = m.box(N, lo), m.box(N, hi)
    en, ex = (m.P < e) & ~np.isnan(e), m.P >= x
    row = {"coin": coin, "N": N, "lo": lo, "hi": hi, "years": {}, "curve": {}}
    for cost in (0.12, 0.3):
        for y in range(2021, 2027):
            a, b = m.idx(f"{y}-01-01"), (m.idx(f"{y + 1}-01-01") if y < 2026 else len(m.P) - 1)
            a = max(a, m.st[N])
            r = evaluate(m, run_rule(m, en, ex, a, b, cost=cost), a, b, 6); r.pop("curve", None)
            row["years"][f"{cost}_{y}"] = {k: r.get(k) for k in ("real", "hedged", "mdd_real", "per_year", "stops")}
        a, b = m.idx("2023-01-01"), len(m.P) - 1
        r = evaluate(m, run_rule(m, en, ex, a, b, cost=cost), a, b, 6)
        days = m.days[m.dpos[a]:m.dpos[b] + 1]
        row["curve"][str(cost)] = [[str(d)[:10], round(float(v), 3)] for d, v in zip(days[::3], r["curve"][::3])]
        row[f"test_{cost}"] = {k: r.get(k) for k in ("real", "hedged", "mdd_real", "per_year", "stops", "win_real", "worst_real")}
    out.append(row)
    print(f"\n{coin} {N}일 P{int(lo*100)}→P{int(hi*100)}  검증(2023~) 0.12: {row['test_0.12']['real']:.1f}% MDD {row['test_0.12']['mdd_real']:.1f} | 0.3: {row['test_0.3']['real']:.1f}%")
    for cost in (0.12, 0.3):
        print(f"  비용{cost}: " + " · ".join(f"{y} {row['years'][f'{cost}_{y}']['real']:.1f}%" for y in range(2021, 2027)))
json.dump(out, open(f"{HERE}/lab_final_results.json", "w"), ensure_ascii=False, default=float)
