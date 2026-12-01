"""1초 미시구조: 업비트 KRW-BTC 1초 vs Binance 현물 BTCUSDT 1초 (최근 약 3개월).
환율: fx_minute.npy 가 있으면 1분, 없으면 1시간 (직전 값).
(1) 선행·후행  (2) 간격별 김프 변동  (3) 순간 이탈 진입 매매  (4) 분 종가 대비 분 안 체결 개선 여지
출력: lab_sec_results.json
"""
import json, os, sys
import numpy as np, pandas as pd
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, fx_hourly

HERE = os.path.dirname(os.path.abspath(__file__))
def load(path):
    a = np.load(path); return a[:, 0].astype(np.int64), a[:, 1]
ut, up = load(f"{D}/sec/upbit_KRW-BTC.npy"); bt, bp = load(f"{D}/sec/binspot_BTCUSDT.npy")
t0, t1 = max(ut[0], bt[0]), min(ut[-1], bt[-1])
grid = np.arange(t0, t1 + 1)
U = up[np.clip(np.searchsorted(ut, grid, side="right") - 1, 0, None)]           # 체결 없던 초는 직전 값
B = bp[np.clip(np.searchsorted(bt, grid, side="right") - 1, 0, None)]
fxp = f"{D}/fx_minute.npy"
if os.path.exists(fxp) and np.load(fxp)[-1, 0] >= t0:
    fa = np.load(fxp); FXs = fa[np.clip(np.searchsorted(fa[:, 0], grid, side="right") - 1, 0, None), 1]; fx_src = "1분"
else:
    fh = fx_hourly(); fts = (fh.index.values.astype("datetime64[s]").astype(np.int64))
    FXs = fh.values[np.clip(np.searchsorted(fts, grid, side="right") - 1, 0, None)]; fx_src = "1시간"
P = (U / (B * FXs) - 1) * 100
R = {"period": [str(pd.Timestamp(t0, unit="s")), str(pd.Timestamp(t1, unit="s"))], "seconds": int(len(grid)), "fx_source": fx_src,
     "upbit_trade_seconds_share": float(len(ut[(ut >= t0) & (ut <= t1)]) / len(grid))}

# (1) 선행·후행: Binance 1초 수익률 → 이후 k초 동안 업비트 누적 수익률 회귀계수
rb = np.diff(np.log(B)); ru = np.diff(np.log(U))
big = np.flatnonzero(np.abs(rb) > 0.0005)                                          # Binance 0.05% 이상 1초 변동
lag = {}
for k in (0, 1, 2, 3, 5, 10, 20, 30, 60, 120, 300):
    idx = big[big + k + 1 < len(ru)]
    cum = np.array([ru[i:i + k + 1].sum() for i in idx]) if k > 0 else ru[idx]
    lag[k] = float(np.polyfit(rb[idx], cum, 1)[0])
R["leadlag_upbit_follow_ratio"] = lag; R["n_big_binance_moves"] = int(len(big))

# (2) 간격별 김프 변화 표준편차 (%p)
R["dp_std"] = {s: float(np.std(P[s:] - P[:-s])) for s in (1, 10, 60, 300, 3600)}
mins = (grid - grid[0]) // 60
dfm = pd.DataFrame({"m": mins, "p": P})
g = dfm.groupby("m").p
rng = (g.max() - g.min()); close = g.last(); lo = g.min(); hi = g.max()
R["intra_minute_range"] = {"median": float(rng.median()), "p90": float(rng.quantile(.9)), "p99": float(rng.quantile(.99))}
R["close_minus_min"] = {"median": float((close - lo).median()), "mean": float((close - lo).mean())}
R["max_minus_close"] = {"median": float((hi - close).median()), "mean": float((hi - close).mean())}

# (3) 순간 이탈 진입: 김프가 직전 10분 평균보다 x%p 낮으면 진입(다음 초), 평균 회복 또는 T초 후 정리. 비용 별도.
roll = pd.Series(P).rolling(600, min_periods=300).mean().shift(1).values
spike = []
for x in (0.10, 0.15, 0.20, 0.30, 0.50):
    for T in (30, 120, 600):
        dev = P - roll; ent = np.flatnonzero(dev < -x)
        trades, i = [], 0
        while True:
            k = np.searchsorted(ent, i)
            if k >= len(ent) or ent[k] + T + 2 >= len(P): break
            ei = ent[k] + 1; seg = P[ei:ei + T]; target = roll[ent[k]]
            hit = np.flatnonzero(seg >= target); xj = ei + (hit[0] if len(hit) else T - 1) + 1
            gross = ((U[xj] - U[ei]) + (B[ei] - B[xj]) * FXs[xj]) / U[ei] * 100 - B[ei] * (FXs[xj] - FXs[ei]) / U[ei] * 100
            trades.append(gross); i = xj + 1
        tr = np.array(trades)
        days = len(P) / 86400
        spike.append({"x": x, "T": T, "n": len(tr), "per_day": len(tr) / days, "gross_mean": float(tr.mean()) if len(tr) else None,
                      "gross_med": float(np.median(tr)) if len(tr) else None, "win_0.12": float((tr > 0.12).mean()) if len(tr) else None,
                      "win_0.2": float((tr > 0.2).mean()) if len(tr) else None})
R["spike_reversion"] = spike

# (4) 박스 신호 체결 개선: 1분 종가 신호 → 다음 분 종가 체결 vs 신호 이후 60초 안 최저(진입)·최고(정리) 김프
#     업비트 1분 김프로 직전 30일 P30/P70 을 계산해야 하나 3개월치뿐이라, 같은 기간 1초 김프의 분포로 대신 근사
q30, q70 = np.quantile(P, .30), np.quantile(P, .70)
mclose = close.values; mstart = (dfm.groupby("m").m.first().index.values * 60)
ent_m = np.flatnonzero(mclose < q30); ext_m = np.flatnonzero(mclose >= q70)
imp_in, imp_out = [], []
for k in ent_m[::5]:
    s = (k + 1) * 60
    if s + 120 < len(P): imp_in.append(P[s + 59] - P[s:s + 60].min())            # 다음 분 종가 대비 그 분 최저
for k in ext_m[::5]:
    s = (k + 1) * 60
    if s + 120 < len(P): imp_out.append(P[s:s + 60].max() - P[s + 59])
R["execution_upside"] = {"entry_close_minus_best_med": float(np.median(imp_in)), "entry_mean": float(np.mean(imp_in)),
                         "exit_best_minus_close_med": float(np.median(imp_out)), "exit_mean": float(np.mean(imp_out)), "q30": float(q30), "q70": float(q70)}
json.dump(R, open(f"{HERE}/lab_sec_results.json", "w"), ensure_ascii=False, indent=1, default=float)
print(json.dumps(R, ensure_ascii=False, indent=1, default=float))
