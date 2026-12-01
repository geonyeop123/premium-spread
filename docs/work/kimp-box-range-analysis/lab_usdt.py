"""USDT 직접 매매(국내 거래소 원화 마켓): 테더 프리미엄 박스.

테더 프리미엄 tp = USDT원화가 / 공식환율(1분) − 1.  직전 N일 분 단위 tp 의 P_lo 아래면 원화로 USDT 매수(다음 분),
P_hi 이상이면 매도. 최대 보유 60일. 선물·강제청산·펀딩 없음, 자본 = 매수 금액(1배).
손익(원화, %) = USDT 가격 변화 − 비용.  "환율 제외" = tp 변화분(달러 노출 헤지 가정).
비교: 같은 기간 BTC 헤지 박스(업비트 BTC vs Binance 선물, 6배, 95% 정리, 펀딩 포함).
출력: lab_usdt_{venue}_results.json
"""
import itertools, json, os, sys
import numpy as np, pandas as pd
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, run_rule, evaluate, _npy, fx_series

HERE = os.path.dirname(os.path.abspath(__file__))
venue = os.environ.get("LAB_VENUE", "upbit")
usdt = _npy(f"{D}/min/{venue}_KRW-USDT.npy")
fx = fx_series("minute")
U = usdt.values; T = usdt.index.values
FXv = fx.values[np.clip(fx.index.searchsorted(usdt.index, side="right") - 1, 0, None)]
tp = (U / FXv - 1) * 100
dv = ((usdt.index + pd.Timedelta(hours=9)).normalize()).tz_localize(None).values
days = np.unique(dv); st = np.append(np.searchsorted(dv, days), len(U)); dpos = np.searchsorted(days, dv)
def box(N, q):
    a = np.full(len(days), np.nan)
    for d in range(N, len(days)): a[d] = np.quantile(tp[st[d - N]:st[d]], q)
    return a[dpos]

def run(N, lo, hi, cost, start, end, timeout_d=60):
    e, x = box(N, lo), box(N, hi)
    ent = np.flatnonzero((tp < e) & ~np.isnan(e)); ext = np.flatnonzero(tp >= x)
    out, i0 = [], start
    while True:
        k = np.searchsorted(ent, i0)
        if k >= len(ent) or ent[k] >= end - 2: break
        ei = ent[k] + 1
        mm = np.searchsorted(ext, ei); xs = ext[mm] if mm < len(ext) else len(U) - 2
        to = np.searchsorted(T, T[ei] + np.timedelta64(timeout_d * 1440, "m"))
        if to <= xs: xs = min(to, len(U) - 2)
        xj = xs + 1
        real = (U[xj] / U[ei] - 1) * 100 - cost
        hedged = real - (FXv[xj] / FXv[ei] - 1) * 100
        out.append((T[ei], T[xj], real, hedged)); i0 = xj + 1
    return out

def summ(tr, start, end):
    yrs = (T[end - 1] - T[start]) / np.timedelta64(365, "D")
    if not tr: return {"n": 0}
    r = np.array([t[2] for t in tr]); h = np.array([t[3] for t in tr])
    eq = np.cumsum(r); mdd = float((eq - np.maximum.accumulate(np.maximum(eq, 0))).min())
    held = sum((t[1] - t[0]) / np.timedelta64(1, "D") for t in tr)
    return {"n": len(tr), "per_year": len(tr) / yrs, "real": float(r.sum() / yrs), "hedged": float(h.sum() / yrs), "win": float((r > 0).mean()),
            "worst": float(r.min()), "mdd_closed": mdd, "exposure": float(held / (yrs * 365)), "per_trade": float(r.mean())}
start = st[min(31, len(days) - 1)]; end = len(U)
res = []
for N, lo, hi in itertools.product((21, 30, 60), (.2, .3), (.7, .8)):
    for cost in (0.1, 0.2, 0.3):
        res.append({"N": N, "lo": lo, "hi": hi, "cost": cost, **summ(run(N, lo, hi, cost, max(start, st[N]), end), max(start, st[N]), end)})
# 같은 기간 BTC 헤지 박스
kname = "upbit_KRW-BTC" if venue == "upbit" else "bithumb"
m = Market(f"{D}/min/{kname}.npy", f"{D}/min/binance_fut.npy", fx="minute")
s0 = int(np.searchsorted(m.T, T[start])); s1 = len(m.P) - 1
cmp = []
for N, lo, hi in ((30, .3, .8), (30, .2, .8)):
    m.box_many(N, [lo, hi]); e, x = m.box(N, lo), m.box(N, hi)
    for cost in (0.12, 0.3):
        r = evaluate(m, run_rule(m, (m.P < e) & ~np.isnan(e), m.P >= x, s0, s1, cost=cost), s0, s1, 6); r.pop("curve", None)
        cmp.append({"N": N, "lo": lo, "hi": hi, "cost": cost, **r})
R = {"venue": venue, "period": [str(T[start]), str(T[-1])], "tp_dist": {q: float(np.quantile(tp[start:], q / 100)) for q in (5, 25, 50, 75, 95)},
     "usdt_box": res, "btc_box_same_period": cmp}
json.dump(R, open(f"{HERE}/lab_usdt_{venue}_results.json", "w"), ensure_ascii=False, indent=1, default=float)
print(venue, "기간", R["period"], "테더 프리미엄", {k: round(v, 2) for k, v in R["tp_dist"].items()})
for r in sorted(res, key=lambda r: -r.get("real", -99))[:12]:
    print(f"USDT {r['N']}일 P{int(r['lo']*100)}→P{int(r['hi']*100)} 비용{r['cost']}: 실계좌 {r['real']:.1f}% (환율 제외 {r['hedged']:.1f}) 연 {r['per_year']:.0f}회 거래당 {r['per_trade']:.2f} 승률 {r['win']*100:.0f}% 최악 {r['worst']:.2f} 노출 {r['exposure']*100:.0f}%")
for r in cmp:
    print(f"BTC 헤지 {r['N']}일 P{int(r['lo']*100)}→P{int(r['hi']*100)} 비용{r['cost']}: 실계좌 {r['real']:.1f}% 헤지 {r['hedged']:.1f}% 연 {r['per_year']:.0f}회 MDD {r['mdd_real']:.1f}")
