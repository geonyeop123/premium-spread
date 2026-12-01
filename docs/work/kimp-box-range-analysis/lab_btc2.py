"""BTC 2차 탐색: 짧은 박스(7~45일), 이익 끌고 가기 정리, 레버리지 3~10배, 주변 파라미터 견고성, 환율 급락 정리 보조 결합.
출력: lab_btc2_results.json
"""
import itertools, json, os, sys, time
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, run_rule, evaluate, pnl

HERE = os.path.dirname(os.path.abspath(__file__))
m = Market(f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy")
TR0, TR1, TE0, TE1 = m.idx("2020-04-01"), m.idx("2023-01-01"), m.idx("2023-01-01"), len(m.P) - 1
t0 = time.time()
fx = m.FX; dfx = np.r_[np.full(60, np.nan), fx[60:] / fx[:-60] - 1] * 100

def run_trail(entry, arm, trail, start, end, L=6, cost=0.12, timeout_d=60, delay=1):
    """정리선(arm) 도달 후, 그 뒤 김프 최고점에서 trail(%p) 내려오면 정리. 6배 95% 규칙·최대 보유 유지."""
    ent = np.flatnonzero(entry); armi = np.flatnonzero(arm)
    liq = 1 / L - 0.005; stop_r = 0.95 * liq; n = len(m.P)
    out, i0, tmo = [], start, np.timedelta64(int(timeout_d * 1440), "m")
    while True:
        k = np.searchsorted(ent, i0)
        if k >= len(ent) or ent[k] >= end - 1 - delay: break
        ei = ent[k] + delay
        to = min(np.searchsorted(m.T, m.T[ei] + tmo), n - 1 - delay)
        r = m.F[ei:to + 1] / m.F[ei] - 1; h = np.flatnonzero(r >= stop_r)
        stop_at = ei + h[0] if len(h) else None
        ma = np.searchsorted(armi, ei); a = armi[ma] if ma < len(armi) else None
        xs, why = to, "timeout"
        if a is not None and a < to:
            seg = m.P[a:to + 1]; run_max = np.maximum.accumulate(seg)
            hit = np.flatnonzero(seg <= run_max - trail)
            xs, why = (a + hit[0], "target") if len(hit) else (to, "timeout")
        if stop_at is not None and stop_at < xs: xs, why = stop_at, "stop"
        xj = min(xs + delay, n - 1)
        hd, rl = pnl(m, ei, xj, L, cost)
        out.append({"ei": int(ei), "xj": int(xj), "why": why, "hedged": hd, "real": rl})
        i0 = xj + 1
    return out

def ev2(trades_tr, trades_te, L):
    a = evaluate(m, trades_tr, TR0, TR1, L); b = evaluate(m, trades_te, TE0, TE1, L)
    a.pop("curve", None); b.pop("curve", None); return {"train": a, "test": b}

res = {"short_box": [], "trail": [], "leverage": [], "neighbors": [], "combo": []}
Ns = (7, 14, 21, 30, 45)
for N in Ns: m.box_many(N, [.2, .3, .4, .5, .6, .7, .8])
for cost in (0.12, 0.3):
    for N, lo, hi in itertools.product(Ns, (.2, .3, .4), (.6, .7, .8)):
        if lo >= hi: continue
        e, x = m.box(N, lo), m.box(N, hi); en = (m.P < e) & ~np.isnan(e)
        res["short_box"].append({"cost": cost, "N": N, "lo": lo, "hi": hi,
                                 **ev2(run_rule(m, en, m.P >= x, TR0, TR1, cost=cost), run_rule(m, en, m.P >= x, TE0, TE1, cost=cost), 6)})
print("short_box", round(time.time() - t0), file=sys.stderr)

for cost in (0.12, 0.3):
    for N, lo, hi, tr in itertools.product((21, 30, 45), (.3,), (.6, .7, .8), (0.1, 0.2, 0.4)):
        e, x = m.box(N, lo), m.box(N, hi); en = (m.P < e) & ~np.isnan(e)
        res["trail"].append({"cost": cost, "N": N, "lo": lo, "hi": hi, "trail": tr,
                             **ev2(run_trail(en, m.P >= x, tr, TR0, TR1, cost=cost), run_trail(en, m.P >= x, tr, TE0, TE1, cost=cost), 6)})
print("trail", round(time.time() - t0), file=sys.stderr)

for cost in (0.12, 0.3):
    for L, (N, lo, hi) in itertools.product((3, 6, 8, 10), ((30, .3, .7), (30, .3, .8), (60, .2, .8))):
        if N not in Ns: m.box_many(N, [lo, hi])
        e, x = m.box(N, lo), m.box(N, hi); en = (m.P < e) & ~np.isnan(e)
        res["leverage"].append({"cost": cost, "L": L, "N": N, "lo": lo, "hi": hi,
                                **ev2(run_rule(m, en, m.P >= x, TR0, TR1, L=L, cost=cost), run_rule(m, en, m.P >= x, TE0, TE1, L=L, cost=cost), L)})
print("leverage", round(time.time() - t0), file=sys.stderr)

for cost in (0.12, 0.3):
    for N, lo, hi in ((30, .3, .7), (30, .3, .8)):
        e, x = m.box(N, lo), m.box(N, hi); en = (m.P < e) & ~np.isnan(e)
        m.box_many(N, [.6])
        ex = (m.P >= x) | ((dfx <= -0.3) & (m.P >= m.box(N, .6)))
        res["combo"].append({"cost": cost, "N": N, "lo": lo, "hi": hi, "fx_drop_exit": True,
                             **ev2(run_rule(m, en, ex, TR0, TR1, cost=cost), run_rule(m, en, ex, TE0, TE1, cost=cost), 6)})
print("combo", round(time.time() - t0), file=sys.stderr)
json.dump(res, open(f"{HERE}/lab_btc2_results.json", "w"), ensure_ascii=False, default=float)

def show(rows, title, keys, n=8):
    print(f"\n== {title}")
    rows = sorted(rows, key=lambda r: r["train"]["real"], reverse=True)[:n]
    for r in rows:
        a, b = r["train"], r["test"]
        print("  ", {k: r[k] for k in keys}, f"학습 {a['real']:.1f}% (연 {a['per_year']:.0f}회 MDD {a['mdd_real']:.1f}) → 검증 {b['real']:.1f}% 헤지 {b['hedged']:.1f}% (연 {b['per_year']:.0f}회 MDD {b['mdd_real']:.1f} 정리 {b.get('stops',0)}회)")
for c in (0.12, 0.3):
    show([r for r in res["short_box"] if r["cost"] == c], f"짧은 박스 · 비용 {c}", ("N", "lo", "hi"))
    show([r for r in res["trail"] if r["cost"] == c], f"이익 끌고 가기 · 비용 {c}", ("N", "hi", "trail"), 5)
    show([r for r in res["leverage"] if r["cost"] == c], f"레버리지 · 비용 {c}", ("L", "N", "lo", "hi"), 12)
    show([r for r in res["combo"] if r["cost"] == c], f"환율 급락 정리 결합 · 비용 {c}", ("N", "lo", "hi"), 2)
# 검증 기준 분포(과적합 점검): 짧은 박스 전체의 검증 성과 분포
for c in (0.12, 0.3):
    t = np.array([r["test"]["real"] for r in res["short_box"] if r["cost"] == c])
    print(f"짧은 박스 전체({len(t)}개) 검증 분포 · 비용 {c}: 중앙 {np.median(t):.1f}% 하위10% {np.quantile(t,.1):.1f}% 상위10% {np.quantile(t,.9):.1f}% 양수 {np.mean(t>0)*100:.0f}%")
    for N in Ns:
        tt = [r["test"]["real"] for r in res["short_box"] if r["cost"] == c and r["N"] == N]
        print(f"    N={N}: 검증 중앙 {np.median(tt):.1f}% (최소 {min(tt):.1f}, 최대 {max(tt):.1f})")
