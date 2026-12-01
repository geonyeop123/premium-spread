"""박스 폭 필터: 진입 시점 직전 N일 (P_hi − P_lo) 가 w(%p) 이상일 때만 진입. BTC·XRP, 30·60일.
출력: lab_width_results.json
"""
import itertools, json, os, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, run_rule, evaluate

HERE = os.path.dirname(os.path.abspath(__file__))
C = {"BTC": (f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy", "BTCUSDT"),
     "XRP": (f"{D}/min/bithumb_KRW-XRP.npy", f"{D}/min/binfut_XRPUSDT.npy", "XRPUSDT")}
out = []
for coin, (k, f, s) in C.items():
    m = Market(k, f, fund_symbol=s)
    TR0, TR1, TE1 = m.idx("2020-04-01"), m.idx("2023-01-01"), len(m.P) - 1
    for (N, lo, hi), w, cost in itertools.product(((30, .3, .8), (60, .3, .8)), (0, 0.5, 0.8, 1.0, 1.5), (0.12, 0.3)):
        m.box_many(N, [lo, hi]); e, x = m.box(N, lo), m.box(N, hi)
        en = (m.P < e) & ~np.isnan(e) & ((x - e) >= w)
        row = {"coin": coin, "N": N, "lo": lo, "hi": hi, "w": w, "cost": cost}
        for part, (a, b) in (("train", (max(TR0, m.st[N]), TR1)), ("test", (TR1, TE1)), ("y2025_26", (m.idx("2025-01-01"), TE1))):
            r = evaluate(m, run_rule(m, en, m.P >= x, a, b, cost=cost), a, b, 6); r.pop("curve", None)
            row[part] = {kk: r.get(kk) for kk in ("real", "hedged", "per_year", "mdd_real")}
        out.append(row)
        print(f"{coin} {N}일 폭≥{w} 비용{cost}: 학습 {row['train']['real']:.1f}% → 검증 {row['test']['real']:.1f}% (연 {row['test']['per_year']:.0f}회) · 2025~26 {row['y2025_26']['real']:.1f}% (연 {row['y2025_26']['per_year']:.0f}회)", flush=True)
json.dump(out, open(f"{HERE}/lab_width_results.json", "w"), ensure_ascii=False, default=float)
