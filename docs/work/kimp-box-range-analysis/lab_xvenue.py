"""업비트 ↔ Bithumb BTC 가격차(국내 거래소 간) 재고 회전 차익.

s = 업비트가 / Bithumb가 − 1 (%). 두 거래소에 BTC·원화 재고를 미리 둔다(이체 없음).
s ≥ 직전 N일 P_hi: 업비트 매도 + Bithumb 매수 → s ≤ P50 이면 되돌림.  s ≤ P_lo: 반대 방향.
이익 = 진입·정리 시점 가격차 변화 − 비용(체결 4번). 환율·선물 불필요.
자본(1단위 거래당): 업비트 BTC q + 원화 q + Bithumb BTC q + 원화 q = 4q  (+ BTC 가격 헤지 시 Binance Short 2q/6)
출력: lab_xvenue_results.json
"""
import itertools, json, os, sys
import numpy as np, pandas as pd
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D

HERE = os.path.dirname(os.path.abspath(__file__))
def npy(p):
    a = np.load(p); s = pd.Series(a[:, 1], index=pd.to_datetime(a[:, 0].astype(np.int64), unit="s", utc=True)); return s[~s.index.duplicated()].sort_index()
u, b = npy(f"{D}/min/upbit_KRW-BTC.npy"), npy(f"{D}/min/bithumb.npy")
df = pd.concat({"u": u, "b": b}, axis=1, join="inner"); df = df[df.index >= "2020-04-01"]
s = ((df.u / df.b - 1) * 100).values; T = df.index.values
dv = ((df.index + pd.Timedelta(hours=9)).normalize()).tz_localize(None).values
days = np.unique(dv); st = np.append(np.searchsorted(dv, days), len(s)); dpos = np.searchsorted(days, dv)
R = {"period": [str(df.index[0]), str(df.index[-1])], "minutes": len(s),
     "dist": {q: float(np.quantile(s, q / 100)) for q in (1, 5, 10, 25, 50, 75, 90, 95, 99)},
     "yearly": [[int(y), float(np.median(g)), float(np.quantile(g, .05)), float(np.quantile(g, .95))] for y, g in pd.Series(s, index=df.index).groupby(df.index.year)]}

def box(N, q):
    a = np.full(len(days), np.nan)
    for d in range(N, len(days)): a[d] = np.quantile(s[st[d - N]:st[d]], q)
    return a[dpos]

def run(N, lo, hi, cost, start, end, timeout_d=30):
    L_, H_, M_ = box(N, lo), box(N, hi), box(N, .5)
    out, i = [], start; n = len(s)
    up_e = np.flatnonzero(s >= H_); dn_e = np.flatnonzero(s <= L_)
    while i < end - 2:
        ku, kd = np.searchsorted(up_e, i), np.searchsorted(dn_e, i)
        cu = up_e[ku] if ku < len(up_e) else n; cd = dn_e[kd] if kd < len(dn_e) else n
        k = min(cu, cd)
        if k >= end - 2: break
        side = 1 if cu <= cd else -1; ei = k + 1
        lim = min(np.searchsorted(T, T[ei] + np.timedelta64(timeout_d * 1440, "m")), n - 2)
        seg = s[ei:lim + 1]; mid = M_[ei:lim + 1]
        hit = np.flatnonzero(seg <= mid) if side == 1 else np.flatnonzero(seg >= mid)
        xj = ei + (hit[0] if len(hit) else lim - ei) + 1
        gain = side * (s[ei] - s[xj]) - cost
        out.append((T[ei], T[xj], side, s[ei], s[xj], gain)); i = xj + 1
    return out

def summ(tr, start, end):
    yrs = (T[min(end, len(T) - 1)] - T[start]) / np.timedelta64(365, "D")
    if not tr: return {"n": 0}
    g = np.array([t[5] for t in tr]); held = sum((t[1] - t[0]) / np.timedelta64(1, "D") for t in tr)
    return {"n": len(tr), "per_year": len(tr) / yrs, "gain_mean": float(g.mean()), "gain_med": float(np.median(g)), "win": float((g > 0).mean()),
            "sum_per_year": float(g.sum() / yrs), "on_capital_unhedged": float(g.sum() / yrs / 4), "on_capital_hedged6x": float(g.sum() / yrs / (4 + 2 / 6)),
            "avg_hold_h": float(held / len(tr) * 24), "worst": float(g.min())}
TR0, TR1 = int(np.searchsorted(T, np.datetime64("2020-04-01"))), int(np.searchsorted(T, np.datetime64("2023-01-01")))
res = []
for N, lo, hi in itertools.product((7, 30), (.02, .05, .10, .20), (.80, .90, .95, .98)):
    if round(lo + hi, 2) != 1.0: continue                                      # 대칭만
    for cost in (0.18, 0.6):
        a, bb = run(N, lo, hi, cost, max(TR0, st[N]), TR1), run(N, lo, hi, cost, TR1, len(s) - 1)
        res.append({"N": N, "lo": lo, "hi": hi, "cost": cost, "train": summ(a, max(TR0, st[N]), TR1), "test": summ(bb, TR1, len(s) - 1)})
R["grid"] = res
json.dump(R, open(f"{HERE}/lab_xvenue_results.json", "w"), ensure_ascii=False, indent=1, default=str)
print("기간", R["period"], "분포(%)", {k: round(v, 3) for k, v in R["dist"].items()})
print("연도별 [연도, 중앙, P5, P95]", [[y, round(a, 3), round(b_, 3), round(c, 3)] for y, a, b_, c in R["yearly"]])
for r in res:
    a, b_ = r["train"], r["test"]
    if b_.get("n"):
        print(f"N{r['N']} P{int(r['lo']*100)}/P{int(r['hi']*100)} 비용{r['cost']}: 학습 연 {a.get('per_year',0):.0f}회 거래당 {a.get('gain_mean',0):.3f} → 검증 연 {b_['per_year']:.0f}회 거래당 {b_['gain_mean']:.3f}%p 승률 {b_['win']*100:.0f}% 연합계 {b_['sum_per_year']:.1f}%p 자본대비 {b_['on_capital_unhedged']:.1f}% (헤지 {b_['on_capital_hedged6x']:.1f}%) 보유 {b_['avg_hold_h']:.1f}h")
