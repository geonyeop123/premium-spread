"""김프 전략 연구용 공통 엔진 (분 단위).

- load_pair(korea_npy, foreign_npy): 두 1분봉을 내부 결합하고 직전 1시간 환율·누적 펀딩을 붙인다.
- Market: 가격·김프·일 경계·분위수 기준선 캐시.
- run_rule(): 진입/정리 불리언 배열로 거래를 만든다(다음 분 체결, 최대 보유, 6배 95% 정리 규칙).
- evaluate(): 자본 대비 연 수익(헤지/실계좌), 최대 낙폭(일별 평가), 거래 수, 노출.

손익(한국 진입금 대비 %):
  app   = ((K1-K0) + (F0-F1)·FX1) / K0     — 앱 Tracking 공식 (한국 측 환율 노출 포함)
  fxt   = F0·(FX1-FX0) / K0                — 한국 측 환율 노출분
  fund  = Δ누적펀딩 · F0·FX0 / K0          — Short 펀딩 수취
  hedged = app − fxt + fund − cost          — 환율 헤지
  real   = app + fxt/L + fund − cost        — 실계좌 (USDT 증거금 재평가 포함)
자본 = 한국 진입금 × (1 + 1/L)
"""
import json, os
import numpy as np, pandas as pd

D = os.environ.get("KIMP_DATA_DIR", os.path.dirname(os.path.abspath(__file__)) + "/data")

def _npy(path):
    a = np.load(path)
    s = pd.Series(a[:, 1], index=pd.to_datetime(a[:, 0].astype(np.int64), unit="s", utc=True))
    return s[~s.index.duplicated()].sort_index()

def fx_hourly():
    fxh = pd.Series({pd.Timestamp(t, tz="UTC") + pd.Timedelta(hours=1): p for t, p in json.load(open(f"{D}/fx_hourly.json"))}).sort_index()
    fxh = fxh[(fxh >= 800) & (fxh <= 2500)]
    return fxh[~fxh.index.duplicated()]

def funding(symbol="BTCUSDT"):
    fn = f"{D}/funding_{symbol}.json"
    if not os.path.exists(fn) and symbol == "BTCUSDT":
        fn = f"{D}/funding.json"
    return pd.Series({pd.Timestamp(t, unit="s", tz="UTC"): r for t, r in json.load(open(fn))}).sort_index().cumsum()

def fx_series(kind="hour"):
    """kind='minute': fx_minute.npy(1분) 를 쓰고, 그 앞뒤 공백은 1시간 환율로 채운다."""
    fxh = fx_hourly()
    if kind != "minute" or not os.path.exists(f"{D}/fx_minute.npy"):
        return fxh
    a = np.load(f"{D}/fx_minute.npy")
    fm = pd.Series(a[:, 1], index=pd.to_datetime(a[:, 0].astype(np.int64), unit="s", utc=True))
    fm = fm[~fm.index.duplicated()].sort_index()
    rest = fxh[(fxh.index < fm.index[0]) | (fxh.index > fm.index[-1])]
    return pd.concat([fm, rest]).sort_index()

class Market:
    def __init__(self, korea, foreign, fund_symbol="BTCUSDT", start="2020-01-27", ffill_limit=0, fx="hour"):
        kr, fu = _npy(korea), _npy(foreign)
        fxh = fx_series(fx)
        df = pd.concat({"kr": kr, "fu": fu}, axis=1, join="inner")
        df = df[df.index >= max(fxh.index[0], pd.Timestamp(start, tz="UTC"))]
        i = fxh.index.searchsorted(df.index, side="right") - 1
        df["fx"] = fxh.values[i]
        df = df[(df.index - fxh.index[i]).total_seconds() / 3600 <= 72]
        try:
            cf = funding(fund_symbol); j = cf.index.searchsorted(df.index, side="right") - 1
            df["cf"] = np.where(j >= 0, cf.values[np.clip(j, 0, None)], 0.0)
        except FileNotFoundError:
            df["cf"] = 0.0
        df["p"] = (df.kr / (df.fu * df.fx) - 1) * 100
        df = df[df.p.abs() < 40]
        self.df = df
        self.K, self.F, self.FX, self.CF, self.P = (df[c].values for c in ("kr", "fu", "fx", "cf", "p"))
        self.T = df.index.values
        dv = ((df.index + pd.Timedelta(hours=9)).normalize()).tz_localize(None).values
        self.days = np.unique(dv); self.st = np.append(np.searchsorted(dv, self.days), len(self.P)); self.dpos = np.searchsorted(self.days, dv)
        self.day_end = self.st[1:] - 1                     # 각 KST 날짜의 마지막 분 위치
        self._q = {}

    def idx(self, date):
        return int(np.searchsorted(self.T, np.datetime64(pd.Timestamp(date).tz_localize(None))))

    def box(self, N, q):
        """날짜별 직전 N일 분 단위 분위수 → 분 배열."""
        key = (N, q)
        if key not in self._q:
            a = np.full(len(self.days), np.nan)
            for d in range(N, len(self.days)):
                a[d] = np.quantile(self.P[self.st[d - N]:self.st[d]], q)
            self._q[key] = a
        return self._q[key][self.dpos]

    def box_many(self, N, qs):
        missing = [q for q in qs if (N, q) not in self._q]
        if missing:
            a = np.full((len(self.days), len(missing)), np.nan)
            for d in range(N, len(self.days)):
                a[d] = np.quantile(self.P[self.st[d - N]:self.st[d]], missing)
            for k, q in enumerate(missing): self._q[(N, q)] = a[:, k]

    def ewm(self, halflife_min):
        """지수이동 평균·표준편차 (분 단위 반감기). 당일 값 포함 전 시점까지(1분 지연)."""
        key = ("ewm", halflife_min)
        if key not in self._q:
            s = pd.Series(self.P)
            m = s.ewm(halflife=halflife_min, adjust=False).mean().shift(1)
            v = (s - m).pow(2).ewm(halflife=halflife_min, adjust=False).mean().shift(1)
            self._q[key] = (m.values, np.sqrt(v.values))
        return self._q[key]

def pnl(m, ei, xj, L, cost):
    K, F, FX, CF = m.K, m.F, m.FX, m.CF
    app = ((K[xj] - K[ei]) + (F[ei] - F[xj]) * FX[xj]) / K[ei] * 100
    fxt = F[ei] * (FX[xj] - FX[ei]) / K[ei] * 100
    fnd = (CF[xj] - CF[ei]) * F[ei] * FX[ei] / K[ei] * 100
    return app - fxt + fnd - cost, app + fxt / L + fnd - cost

def run_rule(m, entry, exit_, start, end, L=6, cost=0.3, timeout_d=60, stop=True, delay=1):
    """entry/exit: 분 단위 bool 배열. 한 번에 한 포지션. 반환: 거래 dict 목록."""
    ent = np.flatnonzero(entry); ext = np.flatnonzero(exit_)
    liq = 1 / L - 0.005; stop_r = 0.95 * liq
    out, i0, n = [], start, len(m.P)
    tmo = np.timedelta64(int(timeout_d * 1440), "m")
    while True:
        k = np.searchsorted(ent, i0)
        if k >= len(ent) or ent[k] >= end - 1 - delay: break
        ei = ent[k] + delay
        mm = np.searchsorted(ext, ei); xs = ext[mm] if mm < len(ext) else n - 1 - delay
        to = np.searchsorted(m.T, m.T[ei] + tmo); why = "target"
        if to <= xs: xs, why = min(to, n - 1 - delay), "timeout"
        if stop:
            r = m.F[ei:xs + 1] / m.F[ei] - 1
            h = np.flatnonzero(r >= stop_r)
            if len(h): xs, why = ei + h[0], "stop"
        if xs >= n - 1 - delay: why = "open"
        xj = min(xs + delay, n - 1)
        hd, rl = pnl(m, ei, xj, L, cost)
        out.append({"ei": int(ei), "xj": int(xj), "why": why, "hedged": hd, "real": rl})
        i0 = xj + 1
    return out

def evaluate(m, trades, start, end, L=6, weight=1.0):
    """자본 대비 지표. weight: 이 전략에 배정한 자본 비율(분할 진입용)."""
    end = min(end, len(m.P) - 1)
    yrs = (m.T[end] - m.T[start]) / np.timedelta64(365, "D")
    cap = 1 + 1 / L
    if not trades:
        return {"n": 0, "per_year": 0, "real": 0.0, "hedged": 0.0, "mdd_real": 0.0, "exposure": 0.0}
    real = np.array([t["real"] for t in trades]); hed = np.array([t["hedged"] for t in trades])
    # 일별 평가 손익 곡선 (실계좌): 열린 포지션은 그날 마지막 분 기준 평가
    d0, d1 = m.dpos[start], m.dpos[end]
    # 날짜별 (실현 누적 + 열린 포지션 평가손익)
    realized = np.zeros(d1 - d0 + 1); unreal = np.zeros(d1 - d0 + 1)
    for t in trades:
        do = m.dpos[t["xj"]]
        if do <= d1: realized[max(do - d0, 0):] += t["real"]
        for d in range(max(m.dpos[t["ei"]], d0), min(do, d1 + 1)):
            unreal[d - d0] += pnl(m, t["ei"], m.day_end[d], L, 0.0)[1]
    curve = (realized + unreal) * weight / cap
    peak = np.maximum.accumulate(np.maximum(curve, 0))
    exposure = sum((m.T[t["xj"]] - m.T[t["ei"]]) / np.timedelta64(1, "D") for t in trades) / (yrs * 365)
    return {"n": len(trades), "per_year": len(trades) / yrs, "real": float(real.sum() * weight / cap / yrs), "hedged": float(hed.sum() * weight / cap / yrs),
            "mdd_real": float((curve - peak).min()), "exposure": float(exposure), "win_real": float((real > 0).mean()),
            "worst_real": float(real.min() * weight / cap), "stops": int(sum(t["why"] == "stop" for t in trades)),
            "curve": curve}
