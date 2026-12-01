"""BTC(Bithumb vs Binance 선물) 전략군 비교: A 박스 백분위, B 이동평균 z-score, C 분할 진입, D 펀딩 연계, E 환율 급락 정리 보조.
학습 2020-04~2022 로 고르고 2023~ 검증. 6배, 95% 정리 규칙, 다음 분 체결.
출력: lab_btc_results.json
"""
import itertools, json, os, sys, time
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lab import D, Market, run_rule, evaluate

HERE = os.path.dirname(os.path.abspath(__file__))
L = 6
m = Market(f"{D}/min/bithumb.npy", f"{D}/min/binance_fut.npy")
TR0, TR1, TE0, TE1 = m.idx("2020-04-01"), m.idx("2023-01-01"), m.idx("2023-01-01"), len(m.P) - 1
COSTS = (0.12, 0.3)
t0 = time.time()

def both(entry, exit_, timeout_d=60, weight=1.0):
    r = {}
    for c in COSTS:
        tr = run_rule(m, entry, exit_, TR0, TR1, L=L, cost=c, timeout_d=timeout_d)
        te = run_rule(m, entry, exit_, TE0, TE1, L=L, cost=c, timeout_d=timeout_d)
        r[c] = {"train": evaluate(m, tr, TR0, TR1, L, weight), "test": evaluate(m, te, TE0, TE1, L, weight)}
    return r

def strip(r):
    return {c: {k: {kk: vv for kk, vv in v.items() if kk != "curve"} for k, v in x.items()} for c, x in r.items()}

res = {"A": [], "B": [], "C": [], "D": [], "E": []}
# A. 박스 백분위
for N in (30, 60, 90):
    m.box_many(N, [.1, .2, .3, .7, .8, .9])
for N, lo, hi in itertools.product((30, 60, 90), (.1, .2, .3), (.7, .8, .9)):
    e, x = m.box(N, lo), m.box(N, hi)
    r = both((m.P < e) & ~np.isnan(e), m.P >= x)
    res["A"].append({"params": {"N": N, "lo": lo, "hi": hi}, "r": strip(r)})
print("A done", round(time.time() - t0), file=sys.stderr)

# B. 이동평균 z-score (반감기 분)
for hl, k, xz in itertools.product((360, 1440, 4320, 10080, 43200), (1.0, 1.5, 2.0, 2.5), (0.0, 0.5, 1.0)):
    mu, sd = m.ewm(hl)
    z = (m.P - mu) / np.where(sd > 1e-9, sd, np.nan)
    r = both(z < -k, z > xz, timeout_d=30)
    res["B"].append({"params": {"halflife_h": hl / 60, "k": k, "exit_z": xz}, "r": strip(r)})
print("B done", round(time.time() - t0), file=sys.stderr)

# C. 분할 진입: 3 tranche, 각 자본 1/3, 독립 진입·정리
def tranche(N, los, hi):
    m.box_many(N, list(los) + [hi])
    out = {}
    for c in COSTS:
        agg = {"train": [], "test": []}
        for lo in los:
            e, x = m.box(N, lo), m.box(N, hi)
            for part, (a, b) in (("train", (TR0, TR1)), ("test", (TE0, TE1))):
                agg[part].append(evaluate(m, run_rule(m, (m.P < e) & ~np.isnan(e), m.P >= x, a, b, L=L, cost=c), a, b, L, 1 / len(los)))
        out[c] = {}
        for part, ev in agg.items():
            curve = sum(v["curve"] for v in ev if "curve" in v) if any("curve" in v for v in ev) else np.zeros(1)
            peak = np.maximum.accumulate(np.maximum(curve, 0))
            out[c][part] = {"n": sum(v["n"] for v in ev), "per_year": sum(v["per_year"] for v in ev), "real": sum(v["real"] for v in ev),
                            "hedged": sum(v["hedged"] for v in ev), "mdd_real": float((curve - peak).min()), "exposure": float(np.mean([v["exposure"] for v in ev]))}
    return out
for N, los, hi in itertools.product((60, 90), ((.3, .15, .05), (.3, .2, .1), (.4, .25, .1)), (.7, .8, .9)):
    res["C"].append({"params": {"N": N, "los": los, "hi": hi}, "r": tranche(N, los, hi)})
print("C done", round(time.time() - t0), file=sys.stderr)

# D. 펀딩 연계: (1) 계속 보유(정리 후 바로 재진입) (2) A 최적 후보 + 직전 3일 펀딩 양수일 때만 진입
always = np.ones(len(m.P), bool)
res["D"].append({"params": {"mode": "always_on"}, "r": strip(both(always, np.zeros(len(m.P), bool), timeout_d=3650))})
f3 = np.r_[np.zeros(1), m.CF[1:] - m.CF[:-1]]                        # 분당 펀딩 증가분
cf = m.CF; lag = 3 * 1440
trail = np.r_[np.full(lag, np.nan), cf[lag:] - cf[:-lag]]           # 직전 3일 누적 펀딩
for N, lo, hi, thr in itertools.product((60, 90), (.2, .3), (.8,), (0.0, 0.0003, 0.0009)):
    e, x = m.box(N, lo), m.box(N, hi)
    r = both((m.P < e) & ~np.isnan(e) & (trail > thr), m.P >= x)
    res["D"].append({"params": {"mode": "box+funding", "N": N, "lo": lo, "hi": hi, "trail3d_gt": thr}, "r": strip(r)})
print("D done", round(time.time() - t0), file=sys.stderr)

# E. 환율 급락 정리 보조: 직전 1시간 환율 −0.3% 이상 하락 & 김프 ≥ P60 이면 정리
fx = m.FX; lag = 60
dfx = np.r_[np.full(lag, np.nan), fx[lag:] / fx[:-lag] - 1] * 100
for N, lo, hi in ((60, .2, .8), (90, .3, .8), (60, .3, .7)):
    m.box_many(N, [.6])
    e, x, x60 = m.box(N, lo), m.box(N, hi), m.box(N, .6)
    r = both((m.P < e) & ~np.isnan(e), (m.P >= x) | ((dfx <= -0.3) & (m.P >= x60)))
    res["E"].append({"params": {"N": N, "lo": lo, "hi": hi, "fx_drop_exit": True}, "r": strip(r)})
print("E done", round(time.time() - t0), file=sys.stderr)

json.dump(res, open(f"{HERE}/lab_btc_results.json", "w"), ensure_ascii=False, default=float)

def top(fam, cost, n=5, key="real"):
    rows = [x for x in res[fam] if x["r"][cost]["train"]["n"] >= 8]
    rows.sort(key=lambda x: x["r"][cost]["train"][key], reverse=True)
    return rows[:n]
for cost in COSTS:
    print(f"\n===== 비용 {cost}%p · 학습 기준 상위 (자본 대비 연 %, 실계좌) =====")
    for fam in res:
        for x in top(fam, cost, 3 if fam != "D" else 4):
            a, b = x["r"][cost]["train"], x["r"][cost]["test"]
            print(f"[{fam}] {x['params']}  학습 {a['real']:.1f}% (연 {a['per_year']:.0f}회, MDD {a['mdd_real']:.1f})  → 검증 {b['real']:.1f}% 헤지 {b['hedged']:.1f}% (연 {b['per_year']:.0f}회, MDD {b['mdd_real']:.1f}, 노출 {b['exposure']*100:.0f}%)")
