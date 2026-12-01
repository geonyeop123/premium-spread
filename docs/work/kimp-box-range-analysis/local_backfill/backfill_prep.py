"""로컬 premium_minute 빈 분 채우기 준비 (DB 쓰기 없음).
1) 기존 행과 겹치는 분에서 보존 1분 데이터(빗썸 BTC·Binance 선물 BTC 종가)로 계산한 김프 close 를 대조해 정렬·환율을 검증
2) 빈 분에 넣을 INSERT IGNORE SQL 을 만든다 — open=high=low=avg=close, count=0(채운 행 표식), fx_rate=사용한 1시간 환율
"""
import os, subprocess, sys, io
import numpy as np, pandas as pd
sys.path.insert(0, "/home/yeop/IdeaProjects/premium-spread/.claude/worktrees/docs-kimp-box-range-analysis/docs/work/kimp-box-range-analysis")
from lab import D, _npy, fx_series

OUT = "/home/yeop/.claude/jobs/958ad869/tmp"
q = ("SELECT UNIX_TIMESTAMP(CONVERT_TZ(minute_at,'+00:00',@@session.time_zone)) t, close, fx_rate "
     "FROM premium_minute WHERE symbol='BTC' AND korea_exchange='BITHUMB' AND foreign_exchange='BINANCE' ORDER BY minute_at")
raw = subprocess.run(["mysql", "-h127.0.0.1", "-uapplication", "-papplication", "premiumspread", "--batch", "-e",
                      "SET time_zone='+00:00'; " + q], capture_output=True, text=True).stdout
db = pd.read_csv(io.StringIO(raw), sep="\t")
db["ts"] = pd.to_datetime(db.t.astype(np.int64), unit="s", utc=True)
db = db.set_index("ts")
print("DB rows", len(db), db.index[0], db.index[-1])

kr, fu = _npy(f"{D}/min/bithumb.npy"), _npy(f"{D}/min/binance_fut.npy")
px = pd.concat({"kr": kr, "fu": fu}, axis=1, join="inner")
fxh = fx_series("hour")
_m = np.load(f"{D}/fx_minute_recent.npy")
fxm = pd.Series(_m[:, 1], index=pd.to_datetime(_m[:, 0].astype(np.int64), unit="s", utc=True)).sort_index()
# 1분 환율 우선, 그 구간 밖은 1시간 환율
fxh = pd.concat([fxm, fxh[(fxh.index < fxm.index[0]) | (fxh.index > fxm.index[-1])]]).sort_index()
fxh = fxh[~fxh.index.duplicated()]
i = fxh.index.searchsorted(px.index, side="right") - 1
px["fx"] = fxh.values[i]
px["fx_age_h"] = (px.index - fxh.index[i]).total_seconds() / 3600
px = px[(px.index >= db.index[0] - pd.Timedelta(minutes=5)) & (px.index <= db.index[-1] + pd.Timedelta(minutes=5))]
print("npy rows in range", len(px), px.index[0], px.index[-1])

# 검증: 봉 끝 시각(ts) 기준 김프를 minute_at = ts - shift 에 맞춰 대조
for shift in (60, 0):
    p = px.copy(); p.index = p.index - pd.Timedelta(seconds=shift)
    j = db.join(p, how="inner")
    for fxname, fxv in (("1시간 환율", j.fx), ("앱 저장 환율", j.fx_rate)):
        prem = (j.kr / (j.fu * fxv) - 1) * 100
        d = (prem - j.close).dropna()
        print(f"shift {shift}s · {fxname}: n={len(d)} 평균차 {d.mean():+.4f} 절대차 중앙 {d.abs().median():.4f} P95 {d.abs().quantile(.95):.4f} 상관 {np.corrcoef(prem[d.index], j.close[d.index])[0,1]:.4f}")

# 빈 분 목록: [첫 행, 마지막 행] 사이에서 DB 에 없는 분
full = pd.date_range(db.index[0], db.index[-1], freq="min", tz="UTC")
missing = full.difference(db.index)
p = px.copy(); p.index = p.index - pd.Timedelta(seconds=60)
fill = p.reindex(missing).dropna(subset=["kr", "fu", "fx"])
fill = fill[fill.fx_age_h <= 72]
fill["close"] = (fill.kr / (fill.fu * fill.fx) - 1) * 100
print("빈 분", len(missing), "채울 수 있는 분", len(fill), "못 채우는 분", len(missing) - len(fill))
nf = missing.difference(fill.index)
if len(nf):
    runs = pd.Series(nf).diff().ne(pd.Timedelta(minutes=1)).cumsum()
    g = pd.Series(nf).groupby(runs.values).agg(["first", "last", "count"]).sort_values("count", ascending=False)
    print("못 채우는 구간 상위:\n", g.head(6).to_string())
    print("이유 — 빗썸 없음", int(p.kr.reindex(nf).isna().sum()), "/ Binance 없음", int(p.fu.reindex(nf).isna().sum()))
print("채울 값 분포 P1/P50/P99", np.round(np.percentile(fill.close, [1, 50, 99]), 3))

with open(f"{OUT}/backfill.sql", "w") as f:
    f.write("SET time_zone='+00:00';\n")
    rows = [f"('BITHUMB','BINANCE','BTC','{t.strftime('%Y-%m-%d %H:%M:%S')}',{c:.4f},{c:.4f},{c:.4f},{c:.4f},{c:.4f},0,{x:.4f})"
            for t, c, x in zip(fill.index, fill.close, fill.fx)]
    for k in range(0, len(rows), 1000):
        f.write("INSERT IGNORE INTO premium_minute (korea_exchange, foreign_exchange, symbol, minute_at, high, low, open, close, avg, count, fx_rate) VALUES\n")
        f.write(",\n".join(rows[k:k + 1000]) + ";\n")
print("SQL", f"{OUT}/backfill.sql", len(rows), "rows")
