"""B(z-score) 성과가 환율 정각 계단 착시인지 점검.
(1) 기본(직전 1시간 환율, 계단)  (2) 정각 사이 선형 보간 환율(계단 제거, 미래 정보 1시간 미만 사용 — 상한 점검용)
(3) 계단 환율 + 정각 직후 5분 진입 금지.  A(30일 P30→P70) 도 같은 조건으로 비교.
출력: lab_btc3_results.json
"""
import json, os, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, run_rule, evaluate, fx_hourly

HERE = os.path.dirname(os.path.abspath(__file__))
base = Market(f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy")
interp = Market(f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy")
fxh = fx_hourly()
ts = interp.T.astype("datetime64[s]").astype(np.int64); hx = fxh.index.values.astype("datetime64[s]").astype(np.int64)
interp.FX = np.interp(ts, hx, fxh.values)
interp.P = (interp.K / (interp.F * interp.FX) - 1) * 100
interp._q = {}
minute = (base.T.astype("datetime64[m]").astype(np.int64)) % 60
TR0, TR1, TE0, TE1 = base.idx("2020-04-01"), base.idx("2023-01-01"), base.idx("2023-01-01"), len(base.P) - 1

def ev(m, en, ex, cost, timeout_d):
    a = evaluate(m, run_rule(m, en, ex, TR0, TR1, cost=cost, timeout_d=timeout_d), TR0, TR1, 6)
    b = evaluate(m, run_rule(m, en, ex, TE0, TE1, cost=cost, timeout_d=timeout_d), TE0, TE1, 6)
    a.pop("curve", None); b.pop("curve", None); return {"train": a, "test": b}
res = []
for name, m, block in (("계단 환율", base, False), ("보간 환율", interp, False), ("계단+정각 5분 진입 금지", base, True)):
    ok = (minute >= 5) if block else np.ones(len(m.P), bool)
    for hl, k, xz in ((1440, 1.5, 0.0), (1440, 1.0, 1.0), (4320, 1.0, 1.0), (1440, 2.0, 0.5)):
        mu, sd = m.ewm(hl); z = (m.P - mu) / np.where(sd > 1e-9, sd, np.nan)
        for cost in (0.12, 0.3):
            res.append({"fx": name, "rule": f"B z hl{hl//60}h k{k} x{xz}", "cost": cost, **ev(m, (z < -k) & ok, z > xz, cost, 30)})
    m.box_many(30, [.3, .7])
    e, x = m.box(30, .3), m.box(30, .7)
    for cost in (0.12, 0.3):
        res.append({"fx": name, "rule": "A 30일 P30→P70", "cost": cost, **ev(m, (m.P < e) & ~np.isnan(e) & ok, m.P >= x, cost, 60)})
json.dump(res, open(f"{HERE}/lab_btc3_results.json", "w"), ensure_ascii=False, default=float)
for r in res:
    a, b = r["train"], r["test"]
    print(f"{r['fx']:<16} {r['rule']:<22} 비용{r['cost']:<5} 학습 실 {a['real']:5.1f} 헤지 {a['hedged']:5.1f} | 검증 실 {b['real']:5.1f} 헤지 {b['hedged']:5.1f} (연 {b['per_year']:.0f}회, MDD {b['mdd_real']:.1f})")
