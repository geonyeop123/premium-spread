"""알람 재조정 뒤 신호별 연간 발생 횟수 추정 (BTC Bithumb vs Binance 선물, 1분 종가).

기존: 급변(10분 창 ±0.5%p, 방향별 쿨다운 30분), 1h 신고·신저(직전 60분 종가 극값 대비 0.1%p, 30분), 24h(직전 1440분, 2시간; 24h 가 우선).
신규: 박스 진입 구역 진입(< P30, 히스테리시스 0.05), 정리 구역 진입(≥ P80), 진입선 근접(P30 ~ P30+0.1 진입, 0.05 히스테리시스),
      30일 박스 밖 극단(30일 최고·최저 갱신, 1일 쿨다운), 강제청산 근접 단계(3배, 진행률 50~95%), 60일 기한.
포지션 여부는 수동 3배 전략(하루 4회 확인) 거래로 정한다 — 포지션 없을 때 진입 신호, 보유 중 정리 신호만 '소리'.
앱의 판정 주기는 30초지만 여기서는 1분 종가 기준 근사(1초 튀는 값은 빠진다 — 급변·극단은 실제가 더 잦을 수 있다).
출력: lab_alarm_freq_results.json
"""
import json, os, sys
import numpy as np, pandas as pd
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market

HERE = os.path.dirname(os.path.abspath(__file__))

def manual(m, en, ex, chk, start, end, L, cost, timeout_d=60):
    """lab_manual.manual 과 같은 규칙(그 파일은 import 시 전체 실행이라 여기 옮겨 둔다). 손익 대신 구간·사유만."""
    F, T = m.F, m.T
    stop_r = 0.95 * (1 / L - 0.005)
    ent = np.flatnonzero(en & chk); ext = np.flatnonzero(ex & chk); cks = np.flatnonzero(chk)
    nxt = lambda i: cks[min(np.searchsorted(cks, i), len(cks) - 1)]
    out, i0, n = [], start, len(m.P)
    while True:
        k = np.searchsorted(ent, i0)
        if k >= len(ent) or ent[k] >= end - 2: break
        ei = ent[k] + 1
        mm = np.searchsorted(ext, ei); xs = ext[mm] if mm < len(ext) else end - 2
        to = np.searchsorted(T, T[ei] + np.timedelta64(timeout_d, "D")); why = "target"
        if to < xs: xs, why = nxt(to), "timeout"
        h = np.flatnonzero(F[ei:xs + 1] / F[ei] - 1 >= stop_r)
        kj = min(nxt(ei + h[0] + 1) + 1, n - 1) if len(h) else min(xs + 1, n - 1)
        if len(h): why = "stop"
        out.append({"ei": int(ei), "xj": int(kj), "why": why}); i0 = kj + 1
    return out
m = Market(f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy", fund_symbol="BTCUSDT", fx="minute")
m.box_many(30, [.3, .8]); lo, hi = m.box(30, .3), m.box(30, .8)
P, T, F = m.P, m.T, m.F
s = pd.Series(P)

def cooled(idx, cool_min):
    out, last, cd = [], None, np.timedelta64(cool_min, "m")
    for i in idx:
        if last is None or T[i] - T[last] >= cd:
            out.append(i); last = i
    return out

def zone_cross(below, above_reset):
    """below: 구역 안 조건, above_reset: 구역 밖으로 풀리는 조건. 구역에 '들어간' 분의 index."""
    out, inside = [], False
    for i in np.flatnonzero(below | above_reset):
        if below[i] and not inside: out.append(i); inside = True
        elif above_reset[i] and not below[i]: inside = False
    return np.array(out, int)

ok = ~np.isnan(lo)
m.box_many(30, [.5]); mid = m.box(30, .5)
H = 0.05
# 에피소드 재무장: 한 번 알린 뒤 박스 중앙선(P50)을 지나야 다시 알린다
ep_entry = zone_cross(ok & (P < lo), ok & (P >= mid))
ep_exit = zone_cross(ok & (P >= hi), ok & (P <= mid))
ep_appr = zone_cross(ok & (P >= lo) & (P <= lo + 0.10), ok & (P >= mid))
ep_entry6 = np.array(cooled(ep_entry, 360), int)
entry_x = zone_cross(ok & (P < lo), ok & (P >= lo + H))
exit_x = zone_cross(ok & (P >= hi), ok & (P <= hi - H))
appr_x = zone_cross(ok & (P >= lo) & (P <= lo + 0.10), ok & ((P > lo + 0.10 + H) | (P < lo)))
mn10, mx10 = s.rolling(10, min_periods=8).min().values, s.rolling(10, min_periods=8).max().values
swing_up = cooled(np.flatnonzero(P - mn10 >= 0.5), 30); swing_dn = cooled(np.flatnonzero(mx10 - P >= 0.5), 30)
p1h, q1h = s.shift(1).rolling(60, min_periods=48).max().values, s.shift(1).rolling(60, min_periods=48).min().values
p1d, q1d = s.shift(1).rolling(1440, min_periods=1152).max().values, s.shift(1).rolling(1440, min_periods=1152).min().values
ext1h = cooled(np.flatnonzero(P - p1h >= 0.1), 30) + cooled(np.flatnonzero(q1h - P >= 0.1), 30)
ext1d = cooled(np.flatnonzero(P - p1d >= 0.1), 120) + cooled(np.flatnonzero(q1d - P >= 0.1), 120)
p30, q30 = s.shift(1).rolling(43200, min_periods=34560).max().values, s.shift(1).rolling(43200, min_periods=34560).min().values
ext30 = cooled(np.flatnonzero(P > p30), 1440) + cooled(np.flatnonzero(P < q30), 1440)

kst = pd.DatetimeIndex(T) + pd.Timedelta(hours=9)
chk = (kst.minute.values == 0) & np.isin(kst.hour.values, (9, 13, 18, 23))
en, ex = ok & (P < lo), P >= hi

R = {}
for period, a in (("2023~", m.idx("2023-01-01")), ("2025~", m.idx("2025-01-01"))):
    end = len(P) - 1; yrs = (T[end] - T[a]) / np.timedelta64(365, "D")
    tr = manual(m, en, ex, chk, a, end, 3, 0.2)
    held = np.zeros(len(P), bool)
    for t in tr: held[t["ei"]:t["xj"] + 1] = True
    inr = lambda idx: np.array([i for i in idx if a <= i <= end], int)
    E, X, A = inr(entry_x), inr(exit_x), inr(appr_x)
    liq = 1 / 3 - 0.005
    prog = [float((F[t["ei"]:t["xj"] + 1].max() / F[t["ei"]] - 1) / liq * 100) for t in tr]
    py = lambda n: round(n / yrs, 1)
    R[period] = {
        "years": round(yrs, 2), "trades_per_year": py(len(tr)),
        "box_entry_loud": py(int((~held[E]).sum())), "box_entry_silent": py(int(held[E].sum())),
        "box_exit_loud": py(int(held[X].sum())), "box_exit_silent": py(int((~held[X]).sum())),
        "box_approach": py(int((~held[A]).sum())),
        "ep_entry_loud": py(int((~held[inr(ep_entry)]).sum())), "ep_entry_all": py(len(inr(ep_entry))),
        "ep_entry6_loud": py(int((~held[inr(ep_entry6)]).sum())),
        "ep_exit_loud": py(int(held[inr(ep_exit)].sum())), "ep_exit_all": py(len(inr(ep_exit))),
        "ep_approach_flat": py(int((~held[inr(ep_appr)]).sum())),
        "swing": py(len(inr(swing_up)) + len(inr(swing_dn))),
        "extreme_1h": py(len(inr(ext1h))), "extreme_24h": py(len(inr(ext1d))), "extreme_30d": py(len(inr(ext30))),
        "liq_progress_max": round(max(prog), 1) if prog else 0.0,
        "liq_levels": {b: py(sum(p >= b for p in prog)) for b in (50, 60, 70, 80, 90, 95)},
        "timeout": py(sum(t["why"] == "timeout" for t in tr)), "stops": py(sum(t["why"] == "stop" for t in tr)),
    }
    print(period, json.dumps(R[period], ensure_ascii=False))
json.dump(R, open(f"{HERE}/lab_alarm_freq_results.json", "w"), ensure_ascii=False, indent=1)
