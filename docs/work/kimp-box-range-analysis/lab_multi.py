"""여러 코인 김프 포트폴리오: 코인별 단독 성과 + 자본 슬롯(M) 공유 시뮬레이션.

코인마다 Market(Bithumb 1분 vs Binance 선물 1분, 코인별 펀딩). 규칙은 박스 백분위(직전 N일, 매일 갱신).
슬롯 M개: 자본을 M등분, 신호가 먼저 난 코인부터 빈 슬롯에 진입(같은 코인 중복 보유 없음).
출력: lab_multi_results.json
"""
import heapq, itertools, json, os, sys, time
import numpy as np, pandas as pd
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, run_rule, evaluate, pnl

HERE = os.path.dirname(os.path.abspath(__file__))
L = 6
COINS = {"BTC": (f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy", "BTCUSDT"),
         "ETH": (f"{D}/min/bithumb_KRW-ETH.npy", f"{D}/min/binfut_ETHUSDT.npy", "ETHUSDT"),
         "XRP": (f"{D}/min/bithumb_KRW-XRP.npy", f"{D}/min/binfut_XRPUSDT.npy", "XRPUSDT"),
         "SOL": (f"{D}/min/bithumb_KRW-SOL.npy", f"{D}/min/binfut_SOLUSDT.npy", "SOLUSDT")}
SEL = os.environ.get("LAB_COINS"); COINS = {k: v for k, v in COINS.items() if os.path.exists(v[0]) and os.path.exists(v[1]) and (not SEL or k in SEL.split(","))}
t0 = time.time()
M = {c: Market(k, f, fund_symbol=s) for c, (k, f, s) in COINS.items()}
print("loaded", {c: (str(m.df.index[0])[:10], len(m.P)) for c, m in M.items()}, round(time.time() - t0), file=sys.stderr)
TR0, TR1, TE1 = np.datetime64("2020-04-01"), np.datetime64("2023-01-01"), None

def single_trade(m, ent, ext, i0, end, cost, timeout_d=60, delay=1):
    """i0 이후 첫 진입 거래 1건 (run_rule 과 같은 규칙)."""
    k = np.searchsorted(ent, i0)
    if k >= len(ent) or ent[k] >= end - 1 - delay: return None
    n = len(m.P); ei = ent[k] + delay
    mm = np.searchsorted(ext, ei); xs = ext[mm] if mm < len(ext) else n - 1 - delay
    to = np.searchsorted(m.T, m.T[ei] + np.timedelta64(int(timeout_d * 1440), "m")); why = "target"
    if to <= xs: xs, why = min(to, n - 1 - delay), "timeout"
    r = m.F[ei:xs + 1] / m.F[ei] - 1; h = np.flatnonzero(r >= 0.95 * (1 / L - 0.005))
    if len(h): xs, why = ei + h[0], "stop"
    xj = min(xs + delay, n - 1); hd, rl = pnl(m, ei, xj, L, cost)
    return {"ei": int(ei), "xj": int(xj), "t_in": m.T[ei], "t_out": m.T[xj], "why": why, "hedged": hd, "real": rl}

def signals(N, lo, hi):
    out = {}
    for c, m in M.items():
        m.box_many(N, [lo, hi]); e, x = m.box(N, lo), m.box(N, hi)
        out[c] = (np.flatnonzero((m.P < e) & ~np.isnan(e)), np.flatnonzero(m.P >= x))
    return out

def portfolio(sig, slots, t_start, t_end, cost, coins=None):
    """슬롯 공유 시뮬레이션. 반환: 거래 목록(coin, weight 포함)."""
    coins = coins or list(M)
    ptr = {c: np.datetime64(t_start) for c in coins}; busy = {c: False for c in coins}
    open_heap, trades = [], []                                   # (t_out, coin)
    end_idx = {c: (len(M[c].P) - 1 if t_end is None else int(np.searchsorted(M[c].T, np.datetime64(t_end)))) for c in coins}
    while True:
        cands = []
        for c in coins:
            if busy[c]: continue
            m = M[c]; i0 = int(np.searchsorted(m.T, ptr[c]))
            ent = sig[c][0]; k = np.searchsorted(ent, i0)
            if k < len(ent) and ent[k] < end_idx[c] - 2: cands.append((m.T[ent[k]], c))
        if not cands:
            if not open_heap: break
            _, cc = heapq.heappop(open_heap); busy[cc] = False      # 모든 코인이 보유 중이면 가장 먼저 끝나는 포지션까지 시간을 넘긴다
            continue
        t, c = min(cands)
        while open_heap and open_heap[0][0] <= t:                   # t 이전에 끝난 포지션 반납
            _, cc = heapq.heappop(open_heap); busy[cc] = False
        if len(open_heap) >= slots:                                   # 슬롯이 없으면 가장 빨리 비는 시점 이후로 미룸
            free_t = open_heap[0][0]
            for cc in coins:
                if not busy[cc] and ptr[cc] < free_t: ptr[cc] = free_t
            continue
        m = M[c]; tr = single_trade(m, sig[c][0], sig[c][1], int(np.searchsorted(m.T, t)), end_idx[c], cost)
        if tr is None: ptr[c] = np.datetime64("2100-01-01"); continue
        tr["coin"] = c; tr["weight"] = 1 / slots; trades.append(tr)
        busy[c] = True; heapq.heappush(open_heap, (tr["t_out"], c)); ptr[c] = tr["t_out"] + np.timedelta64(1, "m")
    return trades

def metrics(trades, t_start, t_end):
    t_end = t_end or max(m.T[-1] for m in M.values())
    yrs = (np.datetime64(t_end) - np.datetime64(t_start)) / np.timedelta64(365, "D"); cap = 1 + 1 / L
    if not trades: return {"n": 0, "real": 0, "hedged": 0, "mdd": 0}
    days = pd.date_range(pd.Timestamp(t_start), pd.Timestamp(t_end), freq="D").values
    realized = np.zeros(len(days)); unreal = np.zeros(len(days))
    for tr in trades:
        m = M[tr["coin"]]; w = tr["weight"]
        do = np.searchsorted(days, tr["t_out"]); realized[do:] += tr["real"] * w
        di = np.searchsorted(days, tr["t_in"])
        for d in range(di, do):
            j = int(np.searchsorted(m.T, days[d]))
            if tr["ei"] < j < tr["xj"]: unreal[d] += pnl(m, tr["ei"], j, L, 0.0)[1] * w
    curve = (realized + unreal) / cap; peak = np.maximum.accumulate(np.maximum(curve, 0))
    busy_days = sum((tr["t_out"] - tr["t_in"]) / np.timedelta64(1, "D") * tr["weight"] for tr in trades)
    return {"n": len(trades), "per_year": len(trades) / yrs, "real": float(sum(t["real"] * t["weight"] for t in trades) / cap / yrs),
            "hedged": float(sum(t["hedged"] * t["weight"] for t in trades) / cap / yrs), "mdd": float((curve - peak).min()),
            "utilization": float(busy_days / (yrs * 365)), "by_coin": {c: sum(1 for t in trades if t["coin"] == c) for c in M},
            "curve_days": [str(d)[:10] for d in days[::7]], "curve": [round(float(v), 3) for v in curve[::7]]}

res = {"single": [], "portfolio": []}
GRID = list(itertools.product((30, 60), (.2, .3), (.7, .8)))
for cost in (0.12, 0.3):
    for N, lo, hi in GRID:
        sig = signals(N, lo, hi)
        for c, m in M.items():
            s0 = max(int(np.searchsorted(m.T, TR0)), m.st[N]); s1 = int(np.searchsorted(m.T, TR1)); e1 = len(m.P) - 1
            if s1 - s0 > 1440 * 120:
                a = evaluate(m, run_rule(m, np.isin(np.arange(len(m.P)), sig[c][0]), np.isin(np.arange(len(m.P)), sig[c][1]), s0, s1, L=L, cost=cost), s0, s1, L)
            else: a = {"n": 0, "real": None}
            b = evaluate(m, run_rule(m, np.isin(np.arange(len(m.P)), sig[c][0]), np.isin(np.arange(len(m.P)), sig[c][1]), s1, e1, L=L, cost=cost), s1, e1, L)
            a.pop("curve", None); b.pop("curve", None)
            res["single"].append({"coin": c, "cost": cost, "N": N, "lo": lo, "hi": hi, "train": a, "test": b})
        for slots in sorted({1, 2, len(M)}):
            tr_ = portfolio(sig, slots, "2020-04-01", "2023-01-01", cost); te_ = portfolio(sig, slots, "2023-01-01", None, cost)
            res["portfolio"].append({"cost": cost, "N": N, "lo": lo, "hi": hi, "slots": slots,
                                     "train": metrics(tr_, "2020-04-01", "2023-01-01"), "test": metrics(te_, "2023-01-01", None)})
    print("cost", cost, "done", round(time.time() - t0), file=sys.stderr)
json.dump(res, open(f"{HERE}/lab_multi_results.json", "w"), ensure_ascii=False, default=str)
for cost in (0.12, 0.3):
    print(f"\n=== 비용 {cost}: 코인별 단독 (검증 실계좌 연%, 학습 실계좌)")
    for N, lo, hi in GRID:
        row = [r for r in res["single"] if r["cost"] == cost and (r["N"], r["lo"], r["hi"]) == (N, lo, hi)]
        print(f"  {N}일 P{int(lo*100)}→P{int(hi*100)}: " + " | ".join(f"{r['coin']} {r['test']['real']:.1f} (학습 {r['train']['real'] if r['train']['real'] is None else round(r['train']['real'],1)}, 연 {r['test']['per_year']:.0f}회)" for r in row))
    print(f"=== 비용 {cost}: 포트폴리오")
    for r in sorted([r for r in res["portfolio"] if r["cost"] == cost], key=lambda r: -r["train"]["real"])[:12]:
        a, b = r["train"], r["test"]
        print(f"  {r['N']}일 P{int(r['lo']*100)}→P{int(r['hi']*100)} 슬롯{r['slots']}: 학습 {a['real']:.1f}% (MDD {a['mdd']:.1f}) → 검증 {b['real']:.1f}% 헤지 {b['hedged']:.1f}% MDD {b['mdd']:.1f} 가동률 {b['utilization']*100:.0f}% 거래 {b['by_coin']}")
