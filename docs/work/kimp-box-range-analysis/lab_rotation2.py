"""로테이션 견고성: δ 0.6~1.2 × 보유 구간(BTC 박스 / XRP 박스 / 둘 중 하나) — BTC·ETH·XRP, N=30.
출력: lab_rotation2_results.json
"""
import itertools, json, os, sys
import numpy as np
os.environ.setdefault("LAB_COINS", "BTC,ETH,XRP")
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import lab_rotation as R
from lab import run_rule

HERE = os.path.dirname(os.path.abspath(__file__))
T, M, SEL = R.T, R.M, R.SEL
TR0, TR1 = int(np.searchsorted(T, np.datetime64("2020-04-01"))), int(np.searchsorted(T, np.datetime64("2023-01-01")))
yrs = lambda a, b: (T[b - 1] - T[a]) / np.timedelta64(365, "D")
def windows(coin, N=30, lo=.3, hi=.8):
    m = M[coin]; m.box_many(N, [lo, hi]); e, x = m.box(N, lo), m.box(N, hi)
    act = np.zeros(len(T), bool)
    for seg in ((TR0, TR1), (TR1, len(T) - 1)):
        a0, a1 = int(np.searchsorted(m.T, T[seg[0]])), int(np.searchsorted(m.T, T[seg[1]]))
        for t in run_rule(m, (m.P < e) & ~np.isnan(e), m.P >= x, a0, a1, L=6, cost=0.0):
            act[np.searchsorted(T, m.T[t["ei"]]):np.searchsorted(T, m.T[t["xj"]])] = True
    return act
W = {"BTC 박스": windows("BTC"), "XRP 박스": windows("XRP")}
W["둘 중 하나"] = W["BTC 박스"] | W["XRP 박스"]
r = R.rel(30); st30 = R.st[30]
out = []
for (wname, act), delta, cost in itertools.product(W.items(), (None, 0.6, 0.8, 1.0, 1.2), (0.12, 0.3)):
    row = {"window": wname, "delta": delta, "cost": cost}
    for part, (a, b) in (("train", (max(TR0, st30), TR1)), ("test", (TR1, len(T)))):
        legs, sw, stp = R.simulate(r, delta, cost, act, a, b)
        row[part] = {"real": sum(l[1] for l in legs) / yrs(a, b) / (1 + 1 / 6), "hedged": sum(l[0] for l in legs) / yrs(a, b) / (1 + 1 / 6),
                     "switches_per_year": sw / yrs(a, b), "stops": stp, "legs": len(legs)}
    out.append(row)
    print(f"{wname:<8} δ{str(delta):<5} 비용{cost}: 학습 {row['train']['real']:.1f}% → 검증 {row['test']['real']:.1f}% (헤지 {row['test']['hedged']:.1f}, 갈아타기 연 {row['test']['switches_per_year']:.0f}회, 95% 정리 {row['test']['stops']})", flush=True)
json.dump(out, open(f"{HERE}/lab_rotation2_results.json", "w"), ensure_ascii=False, indent=1, default=float)
