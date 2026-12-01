"""6배 Short 의 강제청산 회피 정리 규칙 검증.

규칙: 보유 중 Binance 선물가가 진입가 대비 STOP = 0.95 × (1/L − 유지증거금 근사 0.5%) 이상 오르면 다음 분에 양쪽 정리.
비교: 같은 거래를 증거금 보충으로 끝까지 들고 간 경우(기존 백테스트).
가격은 1분봉 종가뿐이라 분 안의 고가는 보지 못한다 — 건너뛰기(gap) 위험은 종가 기준 하한이다.
출력: stoprule_results.json
"""
import contextlib, io, json, os, runpy, shutil, tempfile
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
tmp = tempfile.mkdtemp(); shutil.copy(f"{HERE}/tradeoff.py", tmp)
with contextlib.redirect_stdout(io.StringIO()):
    G = runpy.run_path(f"{tmp}/tradeoff.py")
shutil.rmtree(tmp)
TH, QS, P, K, F, FX, CF, T, dpos, st = (G[k] for k in ("TH", "QS", "P", "K", "F", "FX", "CF", "T", "dpos", "st"))
COST, L = 0.3, 6
LIQ = 1 / L - 0.005                 # 강제청산까지 BTC 상승폭 (격리 마진 근사)
STOP = 0.95 * LIQ

def pnl(ei, xj):
    app = ((K[xj] - K[ei]) + (F[ei] - F[xj]) * FX[xj]) / K[ei] * 100
    fxt = F[ei] * (FX[xj] - FX[ei]) / K[ei] * 100
    fnd = (CF[xj] - CF[ei]) * F[ei] * FX[ei] / K[ei] * 100
    return app - fxt + fnd - COST, app + fxt / L + fnd - COST   # 헤지, 실계좌(L배)

def run(N, lo, hi, start, end, stop, timeout_d=60):
    e = TH[N][:, QS.index(lo)][dpos]; x = TH[N][:, QS.index(hi)][dpos]
    ent = np.flatnonzero((P < e) & ~np.isnan(e)); ext = np.flatnonzero(P >= x)
    out, i0, tmo = [], start, np.timedelta64(timeout_d * 1440, "m")
    while True:
        k = np.searchsorted(ent, i0)
        if k >= len(ent) or ent[k] >= end - 2: break
        ei = ent[k] + 1
        m = np.searchsorted(ext, ei); xs = ext[m] if m < len(ext) else len(P) - 2
        to = np.searchsorted(T, T[ei] + tmo); why = "target"
        if to <= xs: xs, why = min(to, len(P) - 2), "timeout"
        if xs >= len(P) - 2: break
        ev = None
        if stop:
            r = F[ei:xs + 1] / F[ei] - 1
            hit = np.flatnonzero(r >= STOP)
            if len(hit):
                h = ei + hit[0]
                ev = {"trigger_rally": float(r[hit[0]] * 100), "next_rally": float((F[h + 1] / F[ei] - 1) * 100),
                      "gap_through": bool(r[hit[0]] >= LIQ or F[h + 1] / F[ei] - 1 >= LIQ),
                      "p_entry": float(P[ei]), "p_stop": float(P[h + 1])}
                xs, why = h, "stop"
        xj = xs + 1
        hd, rl = pnl(ei, xj)
        out.append({"ei": int(ei), "xj": int(xj), "why": why, "hedged": hd, "real": rl, "ev": ev})
        i0 = xj + 1
    return out

a = int(np.searchsorted(T, np.datetime64("2020-04-01T00:00")))
a23 = int(np.searchsorted(T, np.datetime64("2023-01-01T00:00")))
CANDS = [(60, .20, .80), (90, .30, .80), (60, .30, .70), (90, .20, .90)]
res = []
for N, lo, hi in CANDS:
    for pname, s0 in (("2020-04~", a), ("2023~", a23)):
        s0 = max(s0, st[N]); yrs = (T[-1] - T[s0]) / np.timedelta64(365, "D")
        base = run(N, lo, hi, s0, len(P), stop=False)
        rule = run(N, lo, hi, s0, len(P), stop=True)
        stops = [t for t in rule if t["why"] == "stop"]
        # 정리 이후 그 거래를 계속 들고 갔다면(증거금 보충)? 같은 진입의 base 결과
        base_by_ei = {t["ei"]: t for t in base}
        cmp = [(t, base_by_ei.get(t["ei"])) for t in stops]
        cap = 1 + 1 / L
        r = {"N": N, "lo": lo, "hi": hi, "period": pname, "years": float(yrs),
             "base_n": len(base), "rule_n": len(rule), "stops": len(stops),
             "base_real_on_cap": float(sum(t["real"] for t in base) / yrs / cap), "rule_real_on_cap": float(sum(t["real"] for t in rule) / yrs / cap),
             "base_hedged_on_cap": float(sum(t["hedged"] for t in base) / yrs / cap), "rule_hedged_on_cap": float(sum(t["hedged"] for t in rule) / yrs / cap),
             "stop_events": [{"entry": str(T[t["ei"]])[:16], "stop": str(T[t["xj"]])[:16], **{k: round(v, 3) if isinstance(v, float) else v for k, v in t["ev"].items()},
                              "dp": round(t["ev"]["p_stop"] - t["ev"]["p_entry"], 3), "real_at_stop": round(t["real"], 3), "hedged_at_stop": round(t["hedged"], 3),
                              "real_if_held": round(b["real"], 3) if b else None, "held_why": b["why"] if b else None} for t, b in cmp]}
        res.append(r)
json.dump({"leverage": L, "liq_rally_pct": LIQ * 100, "stop_rally_pct": STOP * 100, "cost": COST, "results": res},
          open(f"{HERE}/stoprule_results.json", "w"), ensure_ascii=False, indent=1)
print(f"6배: 강제청산 근사 +{LIQ*100:.1f}%, 95% 정리선 +{STOP*100:.1f}%")
for r in res:
    print(f"\n{r['N']}일 P{int(r['lo']*100)}→P{int(r['hi']*100)} [{r['period']}] 거래 {r['rule_n']}, 95% 정리 {r['stops']}회 | 자본 대비 연 실계좌: 끝까지 보유 {r['base_real_on_cap']:.1f}% → 95% 정리 {r['rule_real_on_cap']:.1f}% (헤지 {r['base_hedged_on_cap']:.1f}→{r['rule_hedged_on_cap']:.1f})")
    for e in r["stop_events"]:
        print(f"   {e['entry']} 진입(김프 {e['p_entry']:.2f}) → {e['stop']} 정리(김프 {e['p_stop']:.2f}, Δ {e['dp']:+.2f}) BTC +{e['trigger_rally']:.1f}%→다음분 +{e['next_rally']:.1f}% 통과위험 {e['gap_through']} | 손익 실계좌 {e['real_at_stop']:+.2f} (헤지 {e['hedged_at_stop']:+.2f}) / 계속 보유했다면 {('%+.2f' % e['real_if_held']) if e['real_if_held'] is not None else '비교 불가'} ({e['held_why']})")
