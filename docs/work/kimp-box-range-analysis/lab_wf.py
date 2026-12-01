"""분 단위 롤링 검증: 매년 직전 3년(2020-04 이후)으로 박스 조합을 고르고 다음 1년에 시험. 고정 30일 P30→P80 과 비교.
출력: lab_wf_results.json
"""
import itertools, json, os, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, run_rule, evaluate

HERE = os.path.dirname(os.path.abspath(__file__))
venue = os.environ.get("LAB_VENUE", "bithumb")
m = Market(f"{D}/min/{'bithumb' if venue == 'bithumb' else 'upbit_KRW-BTC'}.npy", f"{D}/min/binance_fut.npy")
GRID = list(itertools.product((21, 30, 45, 60), (.2, .3), (.7, .8)))
for N in (21, 30, 45, 60): m.box_many(N, [.2, .3, .7, .8])
sig = {(N, lo, hi): ((m.P < m.box(N, lo)) & ~np.isnan(m.box(N, lo)), m.P >= m.box(N, hi)) for N, lo, hi in GRID}
out = []
for cost in (0.12, 0.3):
    for Y in (2023, 2024, 2025, 2026):
        tr0, tr1 = m.idx(f"{max(Y - 3, 2020)}-{'04' if Y - 3 <= 2020 else '01'}-01"), m.idx(f"{Y}-01-01")
        te1 = m.idx(f"{Y + 1}-01-01") if Y < 2026 else len(m.P) - 1
        sc = sorted(((evaluate(m, run_rule(m, *sig[g], tr0, tr1, cost=cost), tr0, tr1, 6)["real"], g) for g in GRID), reverse=True)
        pick = sc[0][1]
        te = lambda g: evaluate(m, run_rule(m, *sig[g], tr1, te1, cost=cost), tr1, te1, 6)
        p, f = te(pick), te((30, .3, .8))
        best = max((te(g)["real"], g) for g in GRID)
        out.append({"cost": cost, "year": Y, "pick": pick, "pick_test": p["real"], "fixed_test": f["real"], "fixed_mdd": f["mdd_real"],
                    "ex_post_best": best[0], "ex_post_params": best[1]})
        print(f"비용{cost} {Y}: 직전 3년 선택 {pick} → {p['real']:.1f}% | 고정 30일 P30→P80 {f['real']:.1f}% (MDD {f['mdd_real']:.1f}) | 사후 최고 {best[0]:.1f}% {best[1]}")
    sub = [o for o in out if o["cost"] == cost]
    print(f"  평균: 롤링 선택 {np.mean([o['pick_test'] for o in sub]):.1f}% · 고정 {np.mean([o['fixed_test'] for o in sub]):.1f}% · 사후 최고 {np.mean([o['ex_post_best'] for o in sub]):.1f}%")
json.dump(out, open(f"{HERE}/lab_wf_{venue}_results.json", "w"), ensure_ascii=False, default=str)
