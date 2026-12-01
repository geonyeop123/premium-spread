"""코인 간 상대 김프 로테이션.

각 코인 김프 p_c 의 "자기 평소 대비 이탈" r_c = p_c − (직전 N일 p_c 중앙값).
헤지 포지션(한국 현물 Long + Binance 선물 Short)을 들고 있는 동안, r 이 가장 낮은 코인을 들고
다른 코인의 r 이 지금 코인보다 δ 이상 낮아지면 갈아탄다(체결 4번: 비용 cost_switch).
모드: always(항상 보유, 박스와 무관) / box(BTC 30일 박스 진입~정리 구간에서만 보유, BTC 대신 가장 싼 코인을 듦)
출력: lab_rotation_results.json
"""
import itertools, json, os, sys, time
import numpy as np, pandas as pd
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, pnl, run_rule

HERE = os.path.dirname(os.path.abspath(__file__))
L = 6
ALL = {"BTC": (f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy", "BTCUSDT"),
       "ETH": (f"{D}/min/bithumb_KRW-ETH.npy", f"{D}/min/binfut_ETHUSDT.npy", "ETHUSDT"),
       "XRP": (f"{D}/min/bithumb_KRW-XRP.npy", f"{D}/min/binfut_XRPUSDT.npy", "XRPUSDT"),
       "SOL": (f"{D}/min/bithumb_KRW-SOL.npy", f"{D}/min/binfut_SOLUSDT.npy", "SOLUSDT")}
SEL = os.environ.get("LAB_COINS", "BTC,ETH").split(",")
M = {c: Market(*ALL[c][:2], fund_symbol=ALL[c][2]) for c in SEL}
# 공통 시각 격자 (모든 코인에 값이 있는 분)
common = M[SEL[0]].df.index
for c in SEL[1:]: common = common.intersection(M[c].df.index)
T = common.values
pos = {c: M[c].df.index.get_indexer(common) for c in SEL}           # 공통 분 → 코인별 위치
P = np.vstack([M[c].P[pos[c]] for c in SEL])                        # (코인, 분)
dv = ((common + pd.Timedelta(hours=9)).normalize()).tz_localize(None).values
days = np.unique(dv); st = np.append(np.searchsorted(dv, days), len(T)); dpos = np.searchsorted(days, dv)
def rel(N):
    med = np.full((len(SEL), len(days)), np.nan)
    for d in range(N, len(days)): med[:, d] = np.median(P[:, st[d - N]:st[d]], axis=1)
    return P - med[:, dpos]
# 상대 김프 차이 통계: 코인 쌍별 r 차이의 분포
R = {"coins": SEL, "period": [str(common[0]), str(common[-1])]}

def simulate(r, delta, cost, active, start, end):
    """active: 분 단위 bool (보유 허용 구간). cost = 코인 보유 구간 하나의 왕복 비용. 구간이 끝날 때(정리·95% 정리·갈아타기) 한 번 뺀다.
    6배 95% 정리: 들고 있는 코인 선물가가 그 코인 진입가 대비 +15.4% 이상이면 정리하고 그 구간이 끝날 때까지 쉰다.
    delta=None 이면 진입 때만 코인을 고르고 갈아타지 않는다. 반환: (헤지, 실계좌) 손익 리스트, 갈아타기 수, 95% 정리 수."""
    legs, held, ei, switches, stops = [], None, None, 0, 0
    stop_r = 0.95 * (1 / L - 0.005)
    act = np.flatnonzero(active[start:end]) + start
    if not len(act): return legs, 0, 0
    i = act[0]; blocked = False
    while i < end - 1:
        if not active[i]:
            if held is not None:
                c = SEL[held]; hd, rl = pnl(M[c], pos[c][ei], pos[c][i], L, 0.0); legs.append((hd - cost, rl - cost)); held = None
            blocked = False
            nxt = np.searchsorted(act, i)
            if nxt >= len(act): break
            i = act[nxt]; continue
        if held is None:
            if blocked or np.isnan(r[:, i]).any(): i += 1; continue
            held = int(np.nanargmin(r[:, i])); ei = i + 1; i += 1; continue
        c = SEL[held]; m = M[c]
        if m.F[pos[c][i]] / m.F[pos[c][ei]] - 1 >= stop_r:
            hd, rl = pnl(m, pos[c][ei], pos[c][i + 1], L, 0.0); legs.append((hd - cost, rl - cost))
            held = None; blocked = True; stops += 1; i += 1; continue
        if delta is not None:
            cand = int(np.nanargmin(r[:, i]))
            if cand != held and r[cand, i] < r[held, i] - delta:
                hd, rl = pnl(m, pos[c][ei], pos[c][i + 1], L, 0.0)
                legs.append((hd - cost, rl - cost)); switches += 1      # 이 구간의 왕복 비용(진입 반 + 정리 반)
                held = cand; ei = i + 1
        i += 1
    if held is not None:
        c = SEL[held]; hd, rl = pnl(M[c], pos[c][ei], pos[c][end - 1], L, 0.0); legs.append((hd - cost, rl - cost))
    return legs, switches, stops

if __name__ == "__main__":
    t0 = time.time()
    TR0, TR1 = int(np.searchsorted(T, np.datetime64("2020-04-01"))), int(np.searchsorted(T, np.datetime64("2023-01-01")))
    yrs = lambda a, b: (T[b - 1] - T[a]) / np.timedelta64(365, "D")
    out = []
    # 박스 구간: BTC 30일 P30→P80 거래가 열려 있는 분
    mb = M["BTC"]; mb.box_many(30, [.3, .8]); e, x = mb.box(30, .3), mb.box(30, .8)
    box_active = np.zeros(len(T), bool)
    for seg in ((TR0, TR1), (TR1, len(T) - 1)):
        a0 = int(np.searchsorted(mb.T, T[seg[0]])); a1 = int(np.searchsorted(mb.T, T[seg[1]]))
        for t in run_rule(mb, (mb.P < e) & ~np.isnan(e), mb.P >= x, a0, a1, L=L, cost=0.0):
            i0, i1 = np.searchsorted(T, mb.T[t["ei"]]), np.searchsorted(T, mb.T[t["xj"]])
            box_active[i0:i1] = True
    for N in (7, 30):
        r = rel(N)
        diffs = []
        for a, b in itertools.combinations(range(len(SEL)), 2):
            d = r[a] - r[b]; d = d[~np.isnan(d)]
            diffs.append({"pair": f"{SEL[a]}-{SEL[b]}", "std": float(np.std(d)), "p5": float(np.quantile(d, .05)), "p95": float(np.quantile(d, .95))})
        R[f"rel_diff_N{N}"] = diffs
        r_btc = np.where(np.arange(len(SEL))[:, None] == SEL.index("BTC"), -1e9, 1e9) * np.ones((1, len(T)))
        for cost in (0.12, 0.3):
            for name, (a, b) in (("train", (max(TR0, st[N]), TR1)), ("test", (TR1, len(T)))):
                legs, sw, stp = simulate(r_btc, None, cost, box_active, a, b)
                cap = 1 + 1 / L
                out.append({"N": N, "mode": "box_btc_only", "delta": None, "cost": cost, "part": name, "switches_per_year": 0, "stops": stp,
                            "real": sum(l[1] for l in legs) / yrs(a, b) / cap, "hedged": sum(l[0] for l in legs) / yrs(a, b) / cap})
        for mode, active in (("box", box_active),):
            for delta, cost in itertools.product((None, 0.4, 0.8), (0.12, 0.3)):
                for name, (a, b) in (("train", (max(TR0, st[N]), TR1)), ("test", (TR1, len(T)))):
                    legs, sw, stp = simulate(r, delta, cost, active, a, b)
                    hd = sum(l[0] for l in legs); rl = sum(l[1] for l in legs); cap = 1 + 1 / L
                    out.append({"N": N, "mode": mode, "delta": delta, "cost": cost, "part": name, "switches_per_year": sw / yrs(a, b), "stops": stp,
                                "real": rl / yrs(a, b) / cap, "hedged": hd / yrs(a, b) / cap})
        print("N", N, round(time.time() - t0), file=sys.stderr)
    R["sim"] = out
    json.dump(R, open(f"{HERE}/lab_rotation_results.json", "w"), ensure_ascii=False, indent=1, default=float)
    for k in [k for k in R if k.startswith("rel_diff")]: print(k, [(d["pair"], round(d["std"], 3), round(d["p5"], 2), round(d["p95"], 2)) for d in R[k]])
    for o in out:
        if o["part"] == "test":
            tr = next(x for x in out if x["part"] == "train" and all(x[k] == o[k] for k in ("N", "mode", "delta", "cost")))
            print(f"N{o['N']} {o['mode']:<6} δ{o['delta']} 비용{o['cost']}: 학습 실 {tr['real']:.1f}% → 검증 실 {o['real']:.1f}% 헤지 {o['hedged']:.1f}% (갈아타기 연 {o['switches_per_year']:.0f}회, 95% 정리 {o['stops']}회)")
