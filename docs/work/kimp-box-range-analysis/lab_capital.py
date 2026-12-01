"""수익 '금액' 과 리스크 대비 효율 비교 (같은 자본 1억 원 기준).

두 가지 수익률 기준:
  매수금액 대비 = 거래 손익 합 ÷ 빗썸 매수금액 (사용자가 흔히 말하는 '김프 5% 수익')
  자본 대비     = 거래 손익 합 ÷ 총자본.  총자본 = 빗썸 매수금액 + 해외 증거금(매수금액 / L)
  → 같은 자본 C 로 잡을 수 있는 빗썸 매수금액 = C × L / (L + 1).  레버리지는 이 비율만 바꾼다(1배 50%, 6배 86%, 10배 91%).
리스크: 일별 평가 손익 곡선(열린 포지션은 그날 마지막 분 평가) 기준 MDD, 연환산 샤프(일별 변화), 칼마(연수익 / |MDD|),
  최악 거래, 95% 정리 횟수(L 배의 강제청산 거리 95% 지점에서 양쪽 정리).
전략:
  BTC 박스  Bithumb BTC vs Binance 선물, 30일 P30→P80, L = 1~10
  XRP 박스  Bithumb XRP vs Binance 선물, 60일 P30→P80, L = 1~10
  USDT      Bithumb USDT 직접 매수/매도, 30일 P30→P80 (테더 프리미엄), 자본 = 매수금액
  USDT+달러선물  위 + 국내 달러선물 매도, 정각 판단·정규장, 캐리 연 1.5%, 자본 = 매수금액 × 1.1
기간: 공통 2024-01-11 ~ (USDT 자료 시작), BTC·XRP 는 검증 2023-01-01 ~ 도 함께.
출력: lab_capital_results.json
"""
import json, os, sys
import numpy as np, pandas as pd
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, run_rule, evaluate, _npy, fx_series

HERE = os.path.dirname(os.path.abspath(__file__))
CAP_WON = 100_000_000
LS = (1, 2, 3, 4, 5, 6, 8, 10)

def risk(curve, yrs, ann):
    """curve: 자본 대비 누적 % (일별). 반환 MDD, 샤프, 칼마."""
    c = np.asarray(curve, float)
    peak = np.maximum.accumulate(np.maximum(c, 0)); mdd = float((c - peak).min())
    d = np.diff(np.concatenate([[0.0], c]))
    sharpe = float(d.mean() / d.std() * np.sqrt(365)) if d.std() > 0 else 0.0
    return {"mdd": mdd, "sharpe": sharpe, "calmar": float(ann / abs(mdd)) if mdd < 0 else float("inf")}

def row(name, L, cost, per_notional, per_cap, rk, worst_cap, stops, n_year, period):
    notional = CAP_WON * (L / (L + 1) if L else 1 / 1.1) if name.startswith(("BTC", "XRP")) else (CAP_WON if name == "USDT" else CAP_WON / 1.1)
    return {"strategy": name, "L": L, "cost": cost, "period": period, "notional_won": notional,
            "ret_notional": per_notional, "ret_capital": per_cap, "profit_won": CAP_WON * per_cap / 100,
            "mdd": rk["mdd"], "mdd_won": CAP_WON * rk["mdd"] / 100, "sharpe": rk["sharpe"], "calmar": rk["calmar"],
            "worst_trade": worst_cap, "worst_won": CAP_WON * worst_cap / 100, "stops": stops, "per_year": n_year}

out = []
# ---------- BTC / XRP 박스 ----------
for name, (k, f, s, N) in {"BTC 30일": (f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy", "BTCUSDT", 30),
                           "XRP 60일": (f"{D}/min/bithumb_KRW-XRP.npy", f"{D}/min/binfut_XRPUSDT.npy", "XRPUSDT", 60)}.items():
    m = Market(k, f, fund_symbol=s, fx="minute")
    m.box_many(N, [.3, .8]); e, x = m.box(N, .3), m.box(N, .8)
    en, ex = (m.P < e) & ~np.isnan(e), m.P >= x
    end = len(m.P) - 1
    for period, a in (("2023~", m.idx("2023-01-01")), ("2024-01-11~", m.idx("2024-01-11"))):
        yrs = (m.T[end] - m.T[a]) / np.timedelta64(365, "D")
        for L in LS:
            for cost in (0.12, 0.3):
                tr = run_rule(m, en, ex, a, end, L=L, cost=cost)
                r = evaluate(m, tr, a, end, L)
                per_notional = float(sum(t["real"] for t in tr) / yrs)
                out.append(row(name, L, cost, per_notional, r["real"], risk(r["curve"], yrs, r["real"]), r["worst_real"], r["stops"], r["per_year"], period))

# ---------- USDT 직접 / USDT + 달러선물 ----------
U = _npy(f"{D}/min/bithumb_KRW-USDT.npy")
fxh = fx_series("hour")
def daily_curve(T, day_key, trades, mtm, scale):
    """trades: (ei, xj, 확정 % of notional). mtm(ei, j) → 평가 % of notional. scale: notional/capital."""
    days, first = np.unique(day_key, return_index=True)
    last = np.append(first[1:], len(T)) - 1
    dpos = np.searchsorted(days, day_key)
    realized = np.zeros(len(days)); unreal = np.zeros(len(days))
    for ei, xj, r in trades:
        realized[dpos[xj]:] += r
        for d in range(dpos[ei], dpos[xj]): unreal[d] += mtm(ei, last[d])
    return (realized + unreal) * scale

# (1) USDT 직접 — 1분 판단(손익은 원화 USDT 가격이라 환율 시차 영향 없음)
FXv = fxh.values[np.clip(fxh.index.searchsorted(U.index, side="right") - 1, 0, None)]
uv, ut = U.values, U.index.values
tp = (uv / FXv - 1) * 100
dk = ((U.index + pd.Timedelta(hours=9)).normalize()).tz_localize(None).values
days = np.unique(dk); st = np.append(np.searchsorted(dk, days), len(uv)); dpos = np.searchsorted(days, dk)
def qbox(N, q):
    a = np.full(len(days), np.nan)
    for d in range(N, len(days)): a[d] = np.quantile(tp[st[d - N]:st[d]], q)
    return a[dpos]
e, x = qbox(30, .3), qbox(30, .8)
ent, ext = np.flatnonzero((tp < e) & ~np.isnan(e)), np.flatnonzero(tp >= x)
a0 = int(np.searchsorted(ut, np.datetime64("2024-01-11T15:00"))); end = len(uv) - 1
yrs = (ut[end] - ut[a0]) / np.timedelta64(365, "D")
for cost in (0.12, 0.3):
    trades, i0 = [], a0
    while True:
        k = np.searchsorted(ent, i0)
        if k >= len(ent) or ent[k] >= end - 2: break
        ei = ent[k] + 1; mm = np.searchsorted(ext, ei); xs = ext[mm] if mm < len(ext) else end - 1
        to = np.searchsorted(ut, ut[ei] + np.timedelta64(60, "D")); xs = min(xs, to, end - 1); xj = xs + 1
        trades.append((ei, xj, (uv[xj] / uv[ei] - 1) * 100 - cost)); i0 = xj + 1
    cur = daily_curve(ut, dk, trades, lambda ei, j: (uv[j] / uv[ei] - 1) * 100, 1.0)
    cur = cur[dpos[a0]:]
    ann = float(sum(t[2] for t in trades) / yrs)
    out.append(row("USDT", 1, cost, ann, ann, risk(cur, yrs, ann), float(min(t[2] for t in trades)), 0, len(trades) / yrs, "2024-01-11~"))

# (2) USDT + 달러선물 — 정각 판단, 정규장, 캐리 1.5%
on = U.index[(U.index.minute == 0)]; on = on[on.isin(fxh.index)]
U1 = uv[np.clip(U.index.searchsorted(on + pd.Timedelta(minutes=1)), 0, len(uv) - 1)]
FXo = fxh.loc[on].values; tpo = (uv[U.index.searchsorted(on)] / FXo - 1) * 100; To = on.values
kst = on + pd.Timedelta(hours=9); mod = (kst.hour * 60 + kst.minute).values; wd = kst.day_of_week.values
reg = (wd < 5) & (mod >= 525) & (mod < 945)
dko = kst.normalize().tz_localize(None).values
od = np.unique(dko); ost = np.append(np.searchsorted(dko, od), len(To)); odp = np.searchsorted(od, dko)
def obox(N, q):
    a = np.full(len(od), np.nan)
    for d in range(N, len(od)): a[d] = np.quantile(tpo[ost[d - N]:ost[d]], q)
    return a[odp]
e, x = obox(30, .3), obox(30, .8)
ent, ext = np.flatnonzero((tpo < e) & ~np.isnan(e) & reg), np.flatnonzero((tpo >= x) & reg)
a0 = int(np.searchsorted(To, np.datetime64("2024-01-11T15:00"))); end = len(To) - 1
yrs = (To[end] - To[a0]) / np.timedelta64(365, "D")
CARRY = 1.5
def hmtm(ei, j):
    dd = (To[j] - To[ei]) / np.timedelta64(1, "D")
    return (U1[j] / U1[ei] - 1) * 100 - (FXo[j] / FXo[ei] - 1) * 100 - CARRY * dd / 365
for cost in (0.12, 0.3):
    trades, i0 = [], a0
    while True:
        k = np.searchsorted(ent, i0)
        if k >= len(ent) or ent[k] >= end - 1: break
        ei = ent[k]; mm = np.searchsorted(ext, ei + 1); xs = ext[mm] if mm < len(ext) else end
        to = np.searchsorted(To, To[ei] + np.timedelta64(60, "D"))
        if to < xs:
            oo = np.flatnonzero(reg[to:]); xs = to + oo[0] if len(oo) else end
        xs = min(xs, end)
        trades.append((ei, xs, hmtm(ei, xs) - cost)); i0 = xs + 1
    cur = daily_curve(To, dko, trades, hmtm, 1 / 1.1)[odp[a0]:]
    ann = float(sum(t[2] for t in trades) / yrs)
    out.append(row("USDT+달러선물", 0, cost, ann, ann / 1.1, risk(cur, yrs, ann / 1.1), float(min(t[2] for t in trades)) / 1.1, 0, len(trades) / yrs, "2024-01-11~"))

json.dump(out, open(f"{HERE}/lab_capital_results.json", "w"), ensure_ascii=False, indent=1, default=float)
for period in ("2024-01-11~", "2023~"):
    for cost in (0.12, 0.3):
        print(f"\n=== 기간 {period} · 비용 {cost} · 자본 1억 원 ===")
        print("전략            L  매수금액   매수대비%  자본대비%  연수익금(만원)  MDD%   MDD(만원) 최악거래(만원) 95%정리 샤프  칼마")
        for r in out:
            if r["period"] != period or r["cost"] != cost: continue
            print(f"{r['strategy']:12s} {r['L']:>3}  {r['notional_won']/1e4:7.0f}만  {r['ret_notional']:7.1f}  {r['ret_capital']:7.1f}  {r['profit_won']/1e4:10.0f}  "
                  f"{r['mdd']:6.1f}  {r['mdd_won']/1e4:8.0f}  {r['worst_won']/1e4:10.0f}  {r['stops']:5d}  {r['sharpe']:4.1f}  {r['calmar']:5.1f}")
