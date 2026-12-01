"""USDT 매수 + 국내 미국달러선물 매도(환율 헤지) 백테스트.

신호: 테더 프리미엄 tp = USDT원화가 / 공식환율 − 1 (정각 값만 사용).
  2024 이후 공식환율은 1시간 종가뿐이라, 환율이 정확한 정각(UTC hh:00 봉 종료)에만 판단한다.
  박스 = 직전 N일 '정각 tp' 의 P_lo / P_hi, 매일 KST 00:00 갱신. tp < P_lo 면 진입, tp ≥ P_hi 면 정리, 최대 60일.
체결: 신호 다음 분 USDT 가격(1분봉 종가), 선물은 같은 시각 환율로 근사(정각 값, 1분 오차).
선물 거래시간(KST, 평일·공휴일 무시) 안에서만 진입·정리:
  reg   = 정규장 08:45~15:45 → 판단 시각 09~15시
  night = 정규 + 야간 18:00~05:00(월~금 밤 시작) → 판단 시각 09~15, 18~23, 00~04시(화~토 새벽)
  any   = 제한 없음(상한 점검)
손익(매수 금액 대비 %):
  헤지   = (USDT 변화) − (환율 변화) − 캐리(연 c% × 보유일/365) − 비용
           캐리 = 달러선물 매도 포지션이 만기까지 치르는 한미 금리차(커버드 금리 평가, 선물가 = 현물 × (1+r_krw)/(1+r_usd)).
  미헤지 = (USDT 변화) − 비용  (같은 판단 시각 비교용)
자본 = 매수 금액 × (1 + 여유 10%: 위탁증거금 + 일일 정산금). 수익률은 자본 대비 연 %.
LAB_RES=minute: 실제 1분 환율(fx_minute.npy)이 있는 모든 분에서 판단(1분 환율 수집 후).
출력: lab_usdfut_results.json (minute 이면 lab_usdfut_results_minute.json)
"""
import itertools, json, os, sys
import numpy as np, pandas as pd
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, _npy, fx_series

HERE = os.path.dirname(os.path.abspath(__file__))
BUF = 0.10

RES = os.environ.get("LAB_RES", "hour")   # hour: 정각만 / minute: 실제 1분 환율이 있는 모든 분

def load(venue):
    u = _npy(f"{D}/min/{venue}_KRW-USDT.npy")
    if RES == "minute":
        a = np.load(f"{D}/fx_minute.npy")
        fx = pd.Series(a[:, 1], index=pd.to_datetime(a[:, 0].astype(np.int64), unit="s", utc=True))
        fx = fx[~fx.index.duplicated()].sort_index()
        t = u.index[u.index.isin(fx.index)]
    else:
        fx = fx_series("hour")
        # 정각(UTC hh:00) 봉 종료 시점이면서 그 시각의 1시간 환율이 있는 점만
        t = u.index[(u.index.minute == 0)]
        t = t[t.isin(fx.index)]
    U0 = u.loc[t].values; FX = fx.loc[t].values
    # 체결: 다음 분 USDT (없으면 같은 분)
    nxt = u.index.searchsorted(t + pd.Timedelta(minutes=1))
    nxt = np.clip(nxt, 0, len(u) - 1)
    U1 = u.values[nxt]
    tp = (U0 / FX - 1) * 100
    ok = np.abs(tp) < 40
    t, U0, U1, FX, tp = t[ok], U0[ok], U1[ok], FX[ok], tp[ok]
    kst = t + pd.Timedelta(hours=9)
    mod, wd = (kst.hour * 60 + kst.minute).values, kst.day_of_week.values
    reg = (wd < 5) & (mod >= 525) & (mod < 945)                                   # 08:45~15:45
    night = reg | ((wd < 5) & (mod >= 1080)) | ((wd >= 1) & (wd <= 5) & (mod < 300))  # 18:00~05:00
    dv = kst.normalize().tz_localize(None).values
    days = np.unique(dv); st = np.append(np.searchsorted(dv, days), len(t)); dpos = np.searchsorted(days, dv)
    return dict(t=t, T=t.values, U1=U1, FX=FX, tp=tp, open={"reg": reg, "night": night, "any": np.ones(len(t), bool)},
                days=days, st=st, dpos=dpos)

def box(M, N, q, cache={}):
    key = (id(M), N, q)
    if key not in cache:
        a = np.full(len(M["days"]), np.nan); st, tp = M["st"], M["tp"]
        for d in range(N, len(M["days"])): a[d] = np.quantile(tp[st[d - N]:st[d]], q)
        cache[key] = a[M["dpos"]]
    return cache[key]

def run(M, N, lo, hi, hours, start, end, timeout_d=60):
    e, x = box(M, N, lo), box(M, N, hi); op = M["open"][hours]; tp, T = M["tp"], M["T"]
    ent = np.flatnonzero((tp < e) & ~np.isnan(e) & op); ext = np.flatnonzero((tp >= x) & op)
    out, i0 = [], start
    while True:
        k = np.searchsorted(ent, i0)
        if k >= len(ent) or ent[k] >= end - 1: break
        ei = ent[k]
        mm = np.searchsorted(ext, ei + 1); xs = ext[mm] if mm < len(ext) else end - 1
        to = np.searchsorted(T, T[ei] + np.timedelta64(timeout_d, "D"))
        if to < xs:  # 시간 초과: 그 뒤 첫 거래 가능 시각
            oo = np.flatnonzero(op[to:]); xs = to + oo[0] if len(oo) else end - 1
        xs = min(xs, end - 1)
        out.append((ei, xs)); i0 = xs + 1
    return out

def pnl(M, tr, cost, carry):
    U1, FX, T = M["U1"], M["FX"], M["T"]
    rows = []
    for ei, xj in tr:
        days = (T[xj] - T[ei]) / np.timedelta64(1, "D")
        usd = (U1[xj] / U1[ei] - 1) * 100; fxc = (FX[xj] / FX[ei] - 1) * 100
        # 보유 중 최대 환율 상승(선물 일일 정산으로 필요한 현금, 매수 금액 대비 %)
        fx_up = float((FX[ei:xj + 1].max() / FX[ei] - 1) * 100)
        rows.append((T[ei], T[xj], days, usd - fxc - carry * days / 365 - cost, usd - cost, fxc, fx_up))
    return rows

def summ(rows, M, start, end):
    yrs = (M["T"][end - 1] - M["T"][start]) / np.timedelta64(365, "D")
    if not rows: return {"n": 0, "hedged": 0.0, "unhedged": 0.0}
    h = np.array([r[3] for r in rows]); u = np.array([r[4] for r in rows])
    eq = np.cumsum(h); mdd = float((eq - np.maximum.accumulate(np.maximum(eq, 0))).min())
    return {"n": len(rows), "per_year": len(rows) / yrs,
            "hedged": float(h.sum() / yrs / (1 + BUF)), "unhedged": float(u.sum() / yrs),
            "per_trade_h": float(h.mean()), "win_h": float((h > 0).mean()), "worst_h": float(h.min()),
            "mdd_h_closed": mdd / (1 + BUF), "exposure": float(sum(r[2] for r in rows) / (yrs * 365)),
            "max_fx_up": float(max(r[6] for r in rows)), "avg_days": float(np.mean([r[2] for r in rows]))}

def yearly(M, rows, start, end):
    out = {}
    T = M["T"]
    for y in sorted({pd.Timestamp(r[0]).year for r in rows}):
        a, b = np.datetime64(f"{y}-01-01"), np.datetime64(f"{y + 1}-01-01")
        s0 = max(start, int(np.searchsorted(T, a))); s1 = min(end, int(np.searchsorted(T, b)))
        rr = [r for r in rows if a <= r[0] < b]
        yrs = (T[s1 - 1] - T[s0]) / np.timedelta64(365, "D")
        if yrs <= 0.05: continue
        out[y] = {"n": len(rr), "hedged": float(sum(r[3] for r in rr) / yrs / (1 + BUF)), "unhedged": float(sum(r[4] for r in rr) / yrs)}
    return out

R = {}
for venue in ("bithumb", "upbit"):
    M = load(venue)
    start = int(M["st"][31]); end = len(M["T"])
    res = []
    for (N, lo, hi), hours, cost, carry in itertools.product(
            itertools.product((21, 30, 60), (.2, .3), (.7, .8)), ("reg", "night", "any"), (0.12, 0.2, 0.3), (1.0, 1.5, 2.0)):
        s = max(start, int(M["st"][N]))
        rows = pnl(M, run(M, N, lo, hi, hours, s, end), cost, carry)
        r = {"N": N, "lo": lo, "hi": hi, "hours": hours, "cost": cost, "carry": carry, **summ(rows, M, s, end)}
        if cost == 0.12 and carry == 1.5: r["yearly"] = yearly(M, rows, s, end)
        res.append(r)
    R[venue] = {"period": [str(M["t"][start]), str(M["t"][-1])], "points": int(end - start), "rows": res}
    print(f"\n== {venue} {R[venue]['period']}")
    for hours in ("reg", "night", "any"):
        for cost in (0.12, 0.2):
            sel = [r for r in res if r["hours"] == hours and r["cost"] == cost and r["carry"] == 1.5]
            hv = sorted(r["hedged"] for r in sel)
            best = max(sel, key=lambda r: r["hedged"])
            print(f"{hours:5s} 비용{cost}: 헤지 12조합 중앙 {np.median(hv):.1f}% (범위 {hv[0]:.1f}~{hv[-1]:.1f}) · 미헤지 중앙 {np.median([r['unhedged'] for r in sel]):.1f}% · "
                  f"최고 {best['N']}일 P{int(best['lo']*100)}→P{int(best['hi']*100)} {best['hedged']:.1f}% 연{best['per_year']:.0f}회 거래당 {best['per_trade_h']:.2f} 최악 {best['worst_h']:.2f} 보유 {best['avg_days']:.0f}일 환율최대상승 {best['max_fx_up']:.1f}%")
    for N, lo, hi in ((30, .3, .8), (30, .3, .7), (60, .3, .8)):
        for hours in ("reg", "night", "any"):
            r = next(r for r in res if (r["N"], r["lo"], r["hi"], r["hours"], r["cost"], r["carry"]) == (N, lo, hi, hours, 0.12, 1.5))
            print(f"  {N}일 P{int(lo*100)}→P{int(hi*100)} {hours:5s}: 헤지 {r['hedged']:.1f}% 미헤지 {r['unhedged']:.1f}% 연{r['per_year']:.0f}회 · 연도별 " +
                  " ".join(f"{y}:{v['hedged']:.1f}/{v['unhedged']:.1f}" for y, v in r.get("yearly", {}).items()))
json.dump(R, open(f"{HERE}/lab_usdfut_results{'' if RES == 'hour' else '_minute'}.json", "w"), ensure_ascii=False, indent=1, default=str)
