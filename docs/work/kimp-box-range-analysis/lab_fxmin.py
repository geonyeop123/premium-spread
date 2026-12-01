"""1분 환율 vs 1시간 환율: 같은 전략·같은 구간에서 성과 비교 (1분 환율이 있는 구간만).
구간: 2020-04~2022 (학습), 2023-01~(1분 환율 마지막 날짜).
출력: lab_fxmin_results.json
"""
import json, os, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, run_rule, evaluate

HERE = os.path.dirname(os.path.abspath(__file__))
fm_end = str(np.datetime64(int(np.load(f"{D}/fx_minute.npy")[-1, 0]), "s"))[:10]
H = Market(f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy", fx="hour")
Mn = Market(f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy", fx="minute")
SEGS = {"2020-04~2022": ("2020-04-01", "2023-01-01"), f"2023-01~{fm_end}": ("2023-01-01", fm_end)}
RULES = [("A 30일 P30→P70", ("box", 30, .3, .7)), ("A 30일 P30→P80", ("box", 30, .3, .8)), ("A 60일 P20→P80", ("box", 60, .2, .8)),
         ("B z 24h k1.0 x1.0", ("z", 1440, 1.0, 1.0)), ("B z 24h k2.0 x0.5", ("z", 1440, 2.0, 0.5)), ("B z 72h k1.0 x1.0", ("z", 4320, 1.0, 1.0))]
res = []
for fxname, m in (("1시간", H), ("1분", Mn)):
    for rname, (kind, a, b, c) in RULES:
        if kind == "box":
            m.box_many(a, [b, c]); e, x = m.box(a, b), m.box(a, c); en, ex, to = (m.P < e) & ~np.isnan(e), m.P >= x, 60
        else:
            mu, sd = m.ewm(a); z = (m.P - mu) / np.where(sd > 1e-9, sd, np.nan); en, ex, to = z < -b, z > c, 30
        for seg, (s0, s1) in SEGS.items():
            i0, i1 = m.idx(s0), m.idx(s1)
            for cost in (0.12, 0.3):
                r = evaluate(m, run_rule(m, en, ex, i0, i1, cost=cost, timeout_d=to), i0, i1, 6); r.pop("curve", None)
                res.append({"fx": fxname, "rule": rname, "seg": seg, "cost": cost, **r})
json.dump(res, open(f"{HERE}/lab_fxmin_results.json", "w"), ensure_ascii=False, default=float)
for rname, _ in RULES:
    for seg in SEGS:
        for cost in (0.12, 0.3):
            h = next(r for r in res if r["fx"] == "1시간" and r["rule"] == rname and r["seg"] == seg and r["cost"] == cost)
            mm = next(r for r in res if r["fx"] == "1분" and r["rule"] == rname and r["seg"] == seg and r["cost"] == cost)
            print(f"{rname:<20} {seg:<18} 비용{cost:<5} 실계좌 1시간 {h['real']:6.1f}% → 1분 {mm['real']:6.1f}%  | 헤지 {h['hedged']:6.1f} → {mm['hedged']:6.1f} | 연 {h['per_year']:.0f}→{mm['per_year']:.0f}회 MDD {h['mdd_real']:.1f}→{mm['mdd_real']:.1f}")
