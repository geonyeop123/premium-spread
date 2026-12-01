"""수익 극대화 방법론 탐색 리포트 → research.html. 수치는 lab_*_results.json 에서 읽고, 인용 라인은 소스에서 찾는다."""
import json, os, re, sys, html, math
from datetime import date

HERE = os.path.dirname(os.path.abspath(__file__))
TPL = os.path.expanduser("~/.claude/skills/analysis-report/template.html")
branch, sha, today = sys.argv[1:4]
tpl = open(TPL, encoding="utf-8").read()
CSS = re.search(r"<style>(.*?)</style>", tpl, re.S).group(1)
JS = re.search(r"<script>(.*?)</script>", tpl, re.S).group(1)
e = html.escape
J = lambda n: json.load(open(f"{HERE}/{n}"))
def f(x, d=1): return "—" if x is None else f"{x:.{d}f}"
def sg(x, d=1): return f"{x:+.{d}f}"
def pct(x): return f"{x*100:.0f}%"
def src_lines(fn): return open(f"{HERE}/{fn}").read().splitlines()
def ln(fn, marker):
    for i, l in enumerate(src_lines(fn), 1):
        if marker in l: return i
    raise KeyError(marker)
def loc(fn, marker, n): a = ln(fn, marker); return f"docs/work/kimp-box-range-analysis/{fn}:{a}-{a + n - 1}"
def code(fn, marker, n, note):
    a = ln(fn, marker); body = e("\n".join(src_lines(fn)[a - 1:a + n - 1]))
    return f'<div class="code"><div class="loc"><span>{fn}:{a}-{a + n - 1}</span><em>{note}</em></div><pre>{body}</pre></div>'
def table(head, rows, num=()):
    th = "".join(f'<th class="{"num" if j in num else ""}">{h}</th>' for j, h in enumerate(head))
    tr = "".join("<tr>" + "".join(f'<td class="{"num" if j in num else ""}">{c}</td>' for j, c in enumerate(r)) + "</tr>" for r in rows)
    return f'<div class="tbl-wrap"><table class="rules"><thead><tr>{th}</tr></thead><tbody>{tr}</tbody></table></div>'

# ── 결과 읽기 ─────────────────────────────────────────────────────────
btc = J("lab_btc_results.json"); btc2 = J("lab_btc2_results.json"); fin = J("lab_final_results.json")
multi = J("lab_multi_results.json"); rot2 = J("lab_rotation2_results.json"); sec = J("lab_sec_results.json")
xv = J("lab_xvenue_results.json"); teth = J("lab_tether_upbit_results.json"); usdt_b = J("lab_usdt_bithumb_results.json")
fxm = J("lab_fxmin_results.json"); width = J("lab_width_results.json"); wf = J("lab_wf_bithumb_results.json")
def fam(name, pred):
    return next(x for x in btc[name] if pred(x["params"]))
def te(x, c): return x["r"][c]["test"]
B = fam("B", lambda p: p["halflife_h"] == 24.0 and p["k"] == 1.0 and p["exit_z"] == 1.0)
Cg = fam("C", lambda p: p["N"] == 60 and list(p["los"]) == [0.4, 0.25, 0.1] and p["hi"] == 0.8)
Don = fam("D", lambda p: p["mode"] == "always_on")
Dfu = fam("D", lambda p: p["mode"] == "box+funding" and p.get("N") == 60 and p.get("lo") == 0.2 and p.get("trail3d_gt") == 0.0)
FIN = {(r["coin"], r["N"], r["lo"], r["hi"]): r for r in fin}
A_btc = FIN[("BTC", 30, 0.3, 0.8)]; A_xrp = FIN[("XRP", 60, 0.3, 0.8)]; A_eth = FIN[("ETH", 30, 0.3, 0.7)]
pf = {(p["cost"], p["N"], p["lo"], p["hi"], p["slots"]): p for p in multi["portfolio"]}
P1 = {c: pf[(c, 60, 0.3, 0.8, 1)]["test"] for c in (0.12, 0.3)}
R08 = {c: next(r for r in rot2 if r["window"] == "BTC 박스" and r["delta"] == 0.8 and r["cost"] == c) for c in (0.12, 0.3)}
rot_rng = {c: [r["test"]["real"] for r in rot2 if r["window"] == "BTC 박스" and r["delta"] is not None and r["cost"] == c] for c in (0.12, 0.3)}
lev = {(r["cost"], r["L"], r["N"], r["lo"], r["hi"]): r for r in btc2["leverage"]}
short = btc2["short_box"]
yr = lambda r, c, y: r["years"][f"{c}_{y}"]
# 자본·레버리지 (lab_capital.py) · USDT + 달러선물 (lab_usdfut.py)
capr = J("lab_capital_results.json"); ufut = J("lab_usdfut_results.json")
CP = {(r["strategy"], r["L"], r["cost"], r["period"]): r for r in capr}
def man(x): return f"{x / 1e4:,.0f}만"
def cap_row(label, r, stops=True):
    return [label, man(r["notional_won"]), f"{r['ret_notional']:.1f}%", f"{r['ret_capital']:.1f}%", man(r["profit_won"]),
            man(r["mdd_won"]), man(r["worst_won"]), f"{r['stops']}회" if stops else "없음", f"{r['sharpe']:.1f}", f"{r['calmar']:.1f}"]
CAP_HEAD = ["전략 · 레버리지", "빗썸 매수금액", "매수금액 대비 연", "자본 대비 연", "연 수익금", "최대 낙폭(일별 평가)", "최악 거래", "95% 정리", "샤프", "칼마"]
cap_tbl = table(CAP_HEAD, [cap_row(f"{s} {L}배", CP[(s, L, 0.12, "2023~")]) for s, L in
    (("BTC 30일", 1), ("BTC 30일", 2), ("BTC 30일", 3), ("BTC 30일", 4), ("BTC 30일", 6), ("BTC 30일", 10),
     ("XRP 60일", 1), ("XRP 60일", 3), ("XRP 60일", 6), ("XRP 60일", 10))], num=range(1, 10))
com_tbl = table(CAP_HEAD, [cap_row(lab, CP[(s, L, 0.12, "2024-01-11~")], s.startswith(("BTC", "XRP"))) for lab, s, L in
    (("BTC 30일 3배", "BTC 30일", 3), ("BTC 30일 6배", "BTC 30일", 6), ("XRP 60일 3배", "XRP 60일", 3), ("XRP 60일 6배", "XRP 60일", 6),
     ("USDT 직접 (1배)", "USDT", 1), ("USDT + 달러선물", "USDT+달러선물", 0))], num=range(1, 10))
CB = lambda L, c="0.12": CP[("BTC 30일", L, float(c), "2023~")]
UF = {(v, r["N"], r["lo"], r["hi"], r["hours"], r["cost"], r["carry"]): r for v in ufut for r in ufut[v]["rows"]}
HRS = {"reg": "정규장만", "night": "정규+야간", "any": "제한 없음(상한)"}
fut_rows = []
for v, vl in (("bithumb", "Bithumb 2024-01~"), ("upbit", "업비트 2025-01~")):
    for h in ("reg", "night", "any"):
        r = UF[(v, 30, 0.3, 0.8, h, 0.12, 1.5)]
        fut_rows.append([vl, HRS[h], f"{r['hedged']:.1f}%", f"{r['unhedged']:.1f}%", f"{r['per_year']:.0f}회", f"{r['worst_h']:.2f}%",
                         " · ".join(f"{y} {o['hedged']:.1f}" for y, o in r.get("yearly", {}).items())])
fut_tbl = table(["거래소 · 기간", "선물 거래시간", "헤지 (자본 대비 연)", "미헤지 (같은 시각)", "연 거래", "최악 거래", "연도별 헤지"], fut_rows, num=(2, 3, 4, 5))
F11r = UF[("bithumb", 30, 0.3, 0.8, "reg", 0.12, 1.5)]
# 수동 vs 자동 (lab_manual.py). 비용 가정: 자동 0.12%p(지정가 자동), 수동 0.2%p
MN = {(r["coin"], r["mode"], r["L"], r["cost"], r["period"]): r for r in J("lab_manual_results.json")}
CA, CM = 0.12, 0.2
mr = lambda coin, mode, L, per="2023~": MN[(coin, mode, L, CA if mode == "auto" else CM, per)]
def plan_row(label, coin, mode, L):
    a, b = mr(coin, mode, L), mr(coin, mode, L, "2025~")
    return [label, man(a["profit_won"]), man(b["profit_won"]), man(a["worst_won"]), f"{a['stops']}회",
            man(a["worst_gap_won"]) if a["stops"] and mode != "auto" else "—", f"{a['calmar']:.1f}"]
def combo(per, key):
    x, y = mr("BTC", "auto", 4, per), mr("XRP", "auto", 3, per)
    return (x[key] + y[key]) / 2
manual_tbl = table(["운용 · 코인 · 레버리지", "2023~ 연 수익금", "2025~ 연 수익금", "최악 거래", "95% 정리", "정리 뒤 현물 미헤지 최악", "칼마"], [
    plan_row("수동 하루 4회 · BTC 3배", "BTC", "check4", 3), plan_row("수동 하루 4회 · BTC 4배", "BTC", "check4", 4),
    plan_row("수동 하루 2회 · BTC 3배", "BTC", "check2", 3), plan_row("수동 하루 4회 · XRP 3배", "XRP", "check4", 3),
    plan_row("자동 · BTC 3배", "BTC", "auto", 3), plan_row("자동 · BTC 4배", "BTC", "auto", 4),
    plan_row("자동 · XRP 3배", "XRP", "auto", 3), plan_row("자동 · XRP 4배", "XRP", "auto", 4),
    ["자동 · BTC 4배 + XRP 3배 (자본 반반)", man(combo("2023~", "profit_won")), man(combo("2025~", "profit_won")), "—",
     f"{(mr('BTC', 'auto', 4)['stops'] + mr('XRP', 'auto', 3)['stops'])}회 (각 절반 규모)", "—", "—"]], num=range(1, 7))
M3, M4 = mr("BTC", "check4", 3), mr("BTC", "check4", 4)
A3, A4, X3, X4 = mr("BTC", "auto", 3), mr("BTC", "auto", 4), mr("XRP", "auto", 3), mr("XRP", "auto", 4)
M3b, M4b, A3b, A4b = (mr("BTC", m_, L_, "2025~") for m_, L_ in (("check4", 3), ("check4", 4), ("auto", 3), ("auto", 4)))
XM3 = mr("XRP", "check4", 3)

FAMS = [("박스 BTC 30일 P30→P80", A_btc["test_0.12"]["real"], A_btc["test_0.3"]["real"]),
        ("박스 XRP 60일 P30→P80", A_xrp["test_0.12"]["real"], A_xrp["test_0.3"]["real"]),
        ("로테이션 BTC·ETH·XRP δ0.8", R08[0.12]["test"]["real"], R08[0.3]["test"]["real"]),
        ("포트폴리오 4코인 60일 P30→P80", P1[0.12]["real"], P1[0.3]["real"]),
        ("분할 진입 60일 3단", te(Cg, "0.12")["real"], te(Cg, "0.3")["real"]),
        ("박스+펀딩 필터 60일", te(Dfu, "0.12")["real"], te(Dfu, "0.3")["real"]),
        ("z-score 24h (1시간 환율)", te(B, "0.12")["real"], te(B, "0.3")["real"]),
        ("계속 보유(펀딩 수취)", te(Don, "0.12")["real"], te(Don, "0.3")["real"])]

# ── 차트 ─────────────────────────────────────────────────────────────
CHARTS = []
def bar_chart(cid, title, rows, unit="%", note="", step=None):
    """rows: [(label, v1, v2)] 두 계열(비용 0.12 / 0.3) 가로 막대."""
    W, rowh, PL, PR, PT = 1000, 34, 250, 60, 26
    H = PT + rowh * len(rows) + 30
    vals = [v for _, a, b in rows for v in (a, b)]
    lo, hi = min(0, min(vals)), max(vals) * 1.08
    X = lambda v: PL + (W - PL - PR) * (v - lo) / (hi - lo)
    g = ""
    step = step or (5 if hi - lo < 50 else 10)
    v = math.ceil(lo / step) * step
    while v <= hi:
        g += f'<line x1="{X(v):.1f}" x2="{X(v):.1f}" y1="{PT - 6}" y2="{H - 24}" class="g{" z" if v == 0 else ""}"/><text x="{X(v):.1f}" y="{H - 8}" class="ax" text-anchor="middle">{v:g}{unit}</text>'
        v += step
    b = ""
    for i, (lab, a, c) in enumerate(rows):
        y = PT + i * rowh
        b += f'<text x="{PL - 10}" y="{y + 17}" class="lb" text-anchor="end">{e(lab)}</text>'
        for k, (val, cls, off) in enumerate(((a, "c1", 3), (c, "c2", 16))):
            x0, x1 = sorted((X(0), X(val)))
            b += f'<rect x="{x0:.1f}" y="{y + off}" width="{max(x1 - x0, 1):.1f}" height="11" rx="2" class="bar {cls}"><title>{e(lab)} · 비용 {"0.12" if k == 0 else "0.3"}%p: {val:.1f}{unit}</title></rect>'
            b += f'<text x="{(x1 + 4) if val >= 0 else (X(0) + 4):.1f}" y="{y + off + 10}" class="vl" text-anchor="start">{val:.1f}</text>'
    legend = '<span class="lg"><i class="sq c1"></i>비용 0.12%p</span><span class="lg"><i class="sq c2"></i>비용 0.3%p</span>'
    return f'<figure class="chart" id="{cid}"><figcaption><b>{title}</b></figcaption><div class="legend">{legend}</div><div class="chart-box"><svg viewBox="0 0 {W} {H}" role="img" aria-label="{e(title)}">{g}{b}</svg></div>{f"<p class=cap-note>{note}</p>" if note else ""}</figure>'

def dnum(s): return date(int(s[:4]), int(s[5:7]), int(s[8:10])).toordinal()
def line_chart(cid, title, series, unit="%", height=280, note="", xkind="date", xs_label=None):
    W, H, PL, PR, PT, PB = 1000, height, 52, 16, 14, 28
    if xkind == "date":
        conv = dnum
    else:
        conv = float
    allx = [conv(p[0]) for s in series for p in s["pts"]]; ally = [p[1] for s in series for p in s["pts"]]
    x0, x1 = min(allx), max(allx); lo, hi = min(ally + [0]), max(ally)
    pad = (hi - lo) * 0.08 or 1; lo -= pad if lo < 0 else 0; hi += pad
    X = lambda x: PL + (W - PL - PR) * (x - x0) / (x1 - x0); Y = lambda v: PT + (H - PT - PB) * (hi - v) / (hi - lo)
    step = [s for s in (0.1, 0.2, 0.5, 1, 2, 5, 10, 20, 50) if (hi - lo) / s <= 7][0]
    g = ""; v = math.ceil(lo / step) * step
    while v <= hi:
        g += f'<line x1="{PL}" x2="{W - PR}" y1="{Y(v):.1f}" y2="{Y(v):.1f}" class="g{" z" if abs(v) < 1e-9 else ""}"/><text x="{PL - 6}" y="{Y(v) + 4:.1f}" class="ax" text-anchor="end">{v:g}{unit}</text>'
        v += step
    if xkind == "date":
        d0, d1 = date.fromordinal(int(x0)), date.fromordinal(int(x1))
        for yy in range(d0.year + 1, d1.year + 1):
            xx = X(date(yy, 1, 1).toordinal()); g += f'<line x1="{xx:.1f}" x2="{xx:.1f}" y1="{PT}" y2="{H - PB}" class="g"/><text x="{xx + 3:.1f}" y="{H - 9}" class="ax">{yy}</text>'
    else:
        for xv in xs_label:
            g += f'<text x="{X(xv):.1f}" y="{H - 9}" class="ax" text-anchor="middle">{xv:g}초</text>'
    body = ""
    for s in series:
        pts = [(X(conv(p[0])), Y(p[1])) for p in s["pts"]]
        body += f'<path class="ln {s["cls"]}{" dash" if s.get("dash") else ""}" d="M' + " L".join(f"{a:.1f},{c:.1f}" for a, c in pts) + '"/>'
        if s.get("dots"): body += "".join(f'<circle cx="{a:.1f}" cy="{c:.1f}" r="4" class="dt {s["cls"]}"/>' for a, c in pts)
    legend = "".join(f'<span class="lg"><i class="sw {s["cls"]}{" dash" if s.get("dash") else ""}"></i>{e(s["name"])}</span>' for s in series)
    data = {"x0": x0, "x1": x1, "W": W, "PL": PL, "PR": PR, "unit": unit,
            "s": [{"n": s["name"], "c": s["cls"], "x": [conv(p[0]) for p in s["pts"]], "d": [str(p[0]) for p in s["pts"]], "v": [p[1] for p in s["pts"]]} for s in series]}
    CHARTS.append((cid, data))
    return f'<figure class="chart" id="{cid}"><figcaption><b>{title}</b></figcaption><div class="legend">{legend}</div><div class="chart-box"><svg viewBox="0 0 {W} {H}" role="img" aria-label="{e(title)}">{g}{body}<line class="xh" x1="-9" x2="-9" y1="{PT}" y2="{H - PB}"/></svg><div class="tip" hidden></div></div>{f"<p class=cap-note>{note}</p>" if note else ""}</figure>'

HOVER_JS = """(function(){var C=__C__;C.forEach(function(p){var fig=document.getElementById(p[0]),D=p[1];if(!fig)return;var svg=fig.querySelector('svg'),tip=fig.querySelector('.tip'),xh=fig.querySelector('.xh');
function near(a,x){var lo=0,hi=a.length-1;while(hi-lo>1){var m=(lo+hi)>>1;if(a[m]<x)lo=m;else hi=m;}return Math.abs(a[lo]-x)<Math.abs(a[hi]-x)?lo:hi;}
svg.addEventListener('mousemove',function(ev){var r=svg.getBoundingClientRect(),px=(ev.clientX-r.left)/r.width*D.W;if(px<D.PL||px>D.W-D.PR){tip.hidden=true;return;}
var x=D.x0+(px-D.PL)/(D.W-D.PL-D.PR)*(D.x1-D.x0),h='',head='';D.s.forEach(function(s){var i=near(s.x,x);if(!head)head=s.d[i];h+='<div><i class="sw '+s.c+'"></i>'+s.n+' <b>'+s.v[i].toFixed(2)+D.unit+'</b></div>';});
tip.innerHTML='<div class="th">'+head+'</div>'+h;tip.hidden=false;var l=(px/D.W)*r.width;tip.style.left=Math.max(0,Math.min(l+12,r.width-230))+'px';tip.style.top='6px';xh.setAttribute('x1',px);xh.setAttribute('x2',px);});
svg.addEventListener('mouseleave',function(){tip.hidden=true;xh.setAttribute('x1',-9);xh.setAttribute('x2',-9);});});})();"""

ch_fam = bar_chart("chFam", "전략군별 검증 성과 — 2023-01 ~ 2026-12, 6배·95% 정리·실계좌, 자본 대비 연 %", FAMS,
                   note="같은 엔진(다음 분 체결, 펀딩·환율 포함)으로 계산했다. 막대에 마우스를 올리면 값이 보인다.")
ch_cap = bar_chart("chCap", "같은 자본 1억 원의 연 수익금 — BTC 30일 P30→P80, 2023-01 ~ 2026-12, 만 원",
    [(f"{L}배 (매수 {CB(L)['notional_won'] / 1e4:,.0f}만)", CB(L)["profit_won"] / 1e4, CB(L, "0.3")["profit_won"] / 1e4) for L in (1, 2, 3, 4, 5, 6, 8, 10)],
    unit="만", step=500, note="빗썸 쪽은 현금 100%가 필요해 레버리지는 Binance 증거금만 줄인다 — 같은 자본으로 사는 매수금액이 L/(L+1) 로 늘다 멈춘다.")
yrs = list(range(2021, 2027))
ch_year = line_chart("chYear", "연도별 수익 — 비용 0.12%p, 실계좌 (2021~2022 는 학습 구간)",
    [{"name": "BTC 30일 P30→P80", "cls": "c1", "dots": True, "pts": [[f"{y}-07-01", yr(A_btc, 0.12, y)["real"]] for y in yrs]},
     {"name": "XRP 60일 P30→P80", "cls": "c2", "dots": True, "pts": [[f"{y}-07-01", yr(A_xrp, 0.12, y)["real"]] for y in yrs]},
     {"name": "ETH 30일 P30→P70", "cls": "c3", "dots": True, "pts": [[f"{y}-07-01", yr(A_eth, 0.12, y)["real"]] for y in yrs]}],
    note="점 하나가 그 해의 연 수익이다. 2025 년에 세 코인 모두 크게 떨어졌다.")
ch_curve = line_chart("chCurve", "검증 구간 누적 손익 — 실계좌, 자본 대비 % (단순 합)",
    [{"name": "XRP 60일 · 비용 0.12", "cls": "c2", "pts": A_xrp["curve"]["0.12"]},
     {"name": "XRP 60일 · 비용 0.3", "cls": "c2", "dash": True, "pts": A_xrp["curve"]["0.3"]},
     {"name": "BTC 30일 · 비용 0.12", "cls": "c1", "pts": A_btc["curve"]["0.12"]},
     {"name": "BTC 30일 · 비용 0.3", "cls": "c1", "dash": True, "pts": A_btc["curve"]["0.3"]}])
ll = sec["leadlag_upbit_follow_ratio"]
ch_ll = line_chart("chLL", "업비트가 Binance 1초 급변을 따라가는 비율 (1초 데이터, 2026-09~12)",
    [{"name": "따라간 비율", "cls": "c1", "dots": True, "pts": [[float(k), v * 100] for k, v in ll.items() if float(k) <= 120]}],
    xkind="num", xs_label=[0, 10, 20, 30, 60, 120], height=240)

FONTS_HEAD = ('<meta name="claude:viewport-fit-sides" content="cover">\n'
              '<link rel="preconnect" href="https://fonts.googleapis.com"><link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>\n'
              '<link href="https://fonts.googleapis.com/css2?family=Inter:wght@400;500;600&family=Noto+Serif+KR:wght@600&family=Source+Serif+4:opsz,wght@8..60,600&display=swap" rel="stylesheet">')
EXTRA_CSS = """
/* VOICE work: a research report one trader acts on
   IDEA a financial paper's markets page: red tab, the finding as headline, ruled panels on one baseline
   PICTURE strategy-family bar chart at full width under the headline; key figures in a pale panel beside it
   COLOUR white ground, ink #121212, red #e3120b leads the marks, slate #2e6f8e supports, pale #e3ecf0 panels; night #10191e
   TYPE Source Serif 4 / Noto Serif KR 600 display + Inter text
   LAYOUT laptop: headline and verdict left, 2x2 figures right, chart full width below; phone: title, verdict, figures, chart */
:root{color-scheme:light dark;--bg:light-dark(#ffffff,#10191e);--ink:light-dark(#121212,#e9eef1);--dim:light-dark(#46515b,#aab6be);--faint:light-dark(#68737d,#8695a0);--rule:light-dark(#d8dee3,#26353e);--strong:light-dark(#121212,#d9e1e6);--panel:light-dark(#e3ecf0,#182832);--soft:light-dark(#f3f6f8,#14222a);--red:light-dark(#e3120b,#ff6257);--slate:light-dark(#2e6f8e,#78b9d6);--grey:light-dark(#8c979f,#6f7f89);--serif:"Source Serif 4","Noto Serif KR",Georgia,serif;--sans:Inter,"Apple SD Gothic Neo","Malgun Gothic","Noto Sans KR",system-ui,sans-serif;--mono:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;--gl:max(5vw,16px,env(safe-area-inset-left,0px));--gr:max(5vw,16px,env(safe-area-inset-right,0px))}
:root[data-theme=light]{color-scheme:light}
:root[data-theme=dark]{color-scheme:dark}
*{box-sizing:border-box;min-width:0}
html{scroll-padding-top:60px}
body{margin:0;background:var(--bg);color:var(--ink);font:16px/1.6 var(--sans);overflow-x:clip;-webkit-font-smoothing:antialiased}
body::before{content:"";position:fixed;top:0;left:0;right:0;height:env(safe-area-inset-top,0px);background:var(--bg);z-index:6}
b,strong{font-weight:600}
.topnav{position:sticky;top:env(safe-area-inset-top,0px);z-index:5;background:var(--bg);border-bottom:1px solid var(--strong)}
.navin{max-width:1240px;margin:0 auto;padding-left:var(--gl);padding-right:var(--gr);display:flex;align-items:stretch;gap:22px}
.tab{flex:none;background:var(--red);color:#fff;font:600 15px/1 var(--sans);padding:14px 14px 13px;white-space:nowrap}
#toc{flex:1;display:flex;gap:0 20px;overflow-x:auto;scrollbar-width:none;align-items:stretch}
#toc a{flex:none;display:flex;align-items:center;color:var(--dim);text-decoration:none;font-size:14px;white-space:nowrap;border-bottom:3px solid transparent;padding-top:3px}
#toc a:hover{color:var(--ink)}
#toc a.on{color:var(--ink);border-bottom-color:var(--red)}
main{max-width:1240px;margin:0 auto;padding-left:var(--gl);padding-right:var(--gr);padding-bottom:64px}
.head{padding-top:clamp(24px,4vw,44px)}
.headgrid{display:grid;grid-template-columns:minmax(0,1.55fr) minmax(0,1fr);gap:clamp(20px,3.5vw,48px);align-items:stretch}
[data-required=summary-body]{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:4px 32px}
h1{font:600 clamp(30px,4vw,46px)/1.12 var(--serif);letter-spacing:-.02em;margin:0 0 20px;text-wrap:balance;word-break:keep-all}
.verdict ul{margin:0;padding:0;list-style:none;border-top:1px solid var(--strong)}
.verdict li{padding:10px 0;border-bottom:1px solid var(--rule);line-height:1.55;word-break:keep-all}
.kpi{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));grid-auto-rows:1fr;align-self:stretch;background:var(--panel);border-top:3px solid var(--strong);margin-top:6px}
.kpi div{display:flex;flex-direction:column;justify-content:center;padding:16px 16px 18px;border-bottom:1px solid color-mix(in srgb,var(--ink) 13%,transparent)}
.kpi div:nth-child(odd){border-right:1px solid color-mix(in srgb,var(--ink) 13%,transparent)}
.kpi div:nth-last-child(-n+2){border-bottom:0}
.kpi b{display:block;font:600 clamp(28px,3vw,38px)/1.05 var(--serif);letter-spacing:-.02em;font-variant-numeric:tabular-nums;white-space:nowrap}
.kpi b.hot{color:var(--red)}
.kpi span{display:block;margin-top:7px;font-size:13px;color:var(--dim);line-height:1.4;word-break:keep-all}
.meta{display:flex;flex-wrap:wrap;gap:4px 24px;margin:16px 0 0;font-size:13px;color:var(--faint)}
.meta b{font-weight:500;color:var(--dim);margin-right:6px}
section{padding-top:clamp(40px,5vw,64px)}
h2{font:600 clamp(24px,2.6vw,32px)/1.2 var(--serif);letter-spacing:-.015em;margin:0 0 18px;padding-top:12px;border-top:3px solid var(--strong);word-break:keep-all}
h3{font:600 18px/1.35 var(--sans);margin:28px 0 10px}
p{margin:0 0 12px;max-width:72ch}
.note,.sevmap,.cap-note{font-size:14px;color:var(--dim);max-width:none}
.stat-row{display:flex;flex-wrap:wrap;gap:8px;margin:0 0 14px}
.stat{font:inherit;display:inline-flex;align-items:baseline;gap:8px;min-height:44px;padding:8px 14px;border:1px solid var(--rule);background:var(--bg);color:var(--ink);cursor:pointer;border-radius:2px}
.stat .n{font:600 22px/1 var(--serif)}
.stat .l{font-size:14px;color:var(--dim)}
.stat[data-sev=high] .n{color:var(--red)}
.stat[data-sev=med] .n{color:var(--slate)}
.stat:hover{border-color:var(--strong)}
.stat[aria-pressed=true]{border-color:var(--strong);box-shadow:inset 0 -3px 0 var(--red)}
.stat:focus-visible,#toc a:focus-visible{outline:2px solid var(--slate);outline-offset:2px}
.chart{margin:26px 0 0;padding-top:14px;border-top:1px solid var(--rule)}
.chart figcaption{font:600 17px/1.4 var(--sans);word-break:keep-all}
.chart figcaption b{font-weight:600}
.legend{display:flex;flex-wrap:wrap;gap:6px 18px;margin:8px 0 6px;font-size:13px;color:var(--dim)}
.lg{display:inline-flex;align-items:center;gap:7px}
.sw{display:inline-block;width:18px;border-top:2.5px solid currentColor}
.sw.dash{border-top-style:dashed}
.sq{display:inline-block;width:12px;height:12px;background:currentColor}
.c1{color:var(--red);stroke:var(--red)}
.c2{color:var(--slate);stroke:var(--slate)}
.c3{color:var(--grey);stroke:var(--grey)}
.bar.c1{fill:var(--red)}
.bar.c2{fill:var(--slate)}
.dt{stroke:var(--bg);stroke-width:2}
.dt.c1{fill:var(--red)}
.dt.c2{fill:var(--slate)}
.dt.c3{fill:var(--grey)}
.chart-box{position:relative;overflow-x:auto}
.chart svg{display:block;width:100%;min-width:640px;height:auto}
.chart .g{stroke:var(--rule);stroke-width:1}
.chart .g.z{stroke:var(--strong)}
.chart text{paint-order:stroke;stroke:var(--bg);stroke-width:4px;stroke-linejoin:round}
.chart .ax{fill:var(--faint);font:14px var(--sans);font-variant-numeric:tabular-nums}
.chart .lb{fill:var(--ink);font:15px var(--sans)}
.chart .vl{fill:var(--dim);font:13px var(--sans);font-variant-numeric:tabular-nums}
.chart .ln{fill:none;stroke-width:2.5;stroke-linejoin:round}
.chart .ln.dash{stroke-dasharray:7 5;stroke-width:2}
.chart .xh{stroke:var(--faint);stroke-dasharray:3 3}
.tip{position:absolute;pointer-events:none;background:var(--bg);border:1px solid var(--strong);padding:7px 10px;font-size:13px;line-height:1.5;min-width:210px;z-index:2}
.tip .th{color:var(--dim)}
.tip .sw{width:12px;margin-right:6px}
.tbl-wrap{overflow-x:auto;margin:10px 0 18px}
table{border-collapse:collapse;width:100%;font-size:14px}
th{text-align:left;font-weight:600;font-size:13px;color:var(--dim);padding:8px 12px 8px 0;border-bottom:1px solid var(--strong);vertical-align:bottom;word-break:keep-all}
td{padding:8px 12px 8px 0;border-bottom:1px solid var(--rule);vertical-align:top;word-break:keep-all}
th:last-child,td:last-child{padding-right:0}
th.num,td.num{text-align:right;font-variant-numeric:tabular-nums}
td.num{white-space:nowrap}
.flow{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));border-top:1px solid var(--strong)}
.flow-arrow{display:none}
.flow-node{padding:14px 20px 16px 0;margin-right:20px;border-right:1px solid var(--rule)}
.flow-node:last-child{border-right:0;margin-right:0}
.flow-node .t{font-weight:600;font-size:17px}
.flow-node .loc,.locline,.code .loc{font:12.5px/1.5 var(--mono);color:var(--faint);overflow-wrap:anywhere}
.flow-node .d{font-size:15px;color:var(--dim);margin-top:8px}
#findingList{border-top:1px solid var(--strong)}
.finding{padding:24px 0 28px;border-bottom:1px solid var(--rule)}
.finding h3{margin:0 0 6px;font:600 clamp(19px,2vw,23px)/1.35 var(--serif);letter-spacing:-.01em;word-break:keep-all}
.finding .id{font:600 14px var(--sans);color:var(--faint);margin-right:10px}
.badge{display:inline-block;font:600 12.5px/1 var(--sans);padding:4px 7px 3px;margin-right:10px;vertical-align:3px;border-radius:2px;color:#fff;background:var(--grey)}
.badge.high{background:var(--red)}
.badge.med{background:var(--slate)}
.badge.guess{background:transparent;color:var(--dim);border:1px dashed currentColor;vertical-align:1px;margin:0 0 0 4px}
.field{margin-top:14px}
.field>.k{display:block;font-size:13px;font-weight:600;color:var(--dim);margin-bottom:6px}
.field p{font-size:15px}
.scenario{background:var(--soft);padding:12px 16px;border-left:3px solid var(--strong);font-size:15px}
.scenario ol{margin:0;padding-left:20px}
.scenario li{margin:3px 0}
.then{color:var(--red);font-weight:600}
.code{margin:12px 0;border:1px solid var(--rule)}
.code .loc{display:flex;flex-wrap:wrap;justify-content:space-between;gap:4px 12px;padding:6px 12px;background:var(--soft);border-bottom:1px solid var(--rule)}
.code .loc em{font-style:normal;font-family:var(--sans);color:var(--dim)}
.code pre{margin:0;padding:12px;overflow-x:auto;font:13px/1.55 var(--mono)}
.cm{color:var(--faint)}
.compare{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:28px;border-top:1px solid var(--strong);padding-top:16px}
.pane h4{margin:0 0 10px;font:600 18px/1.3 var(--sans);display:flex;flex-wrap:wrap;justify-content:space-between;gap:4px 12px}
.pane h4 .p{font:12.5px var(--mono);color:var(--faint);font-weight:400}
.pane pre{margin:0;padding:12px 14px;background:var(--panel);font:14px/1.75 var(--mono);overflow-x:auto}
.pane .why{margin-top:10px;font-size:15px;color:var(--dim)}
.actions{list-style:none;counter-reset:a;padding:0;margin:0;border-top:1px solid var(--strong)}
.actions li{counter-increment:a;position:relative;padding:14px 0 14px 2.4em;border-bottom:1px solid var(--rule);word-break:keep-all}
.actions li::before{content:counter(a);position:absolute;left:0;top:11px;font:600 22px/1.2 var(--serif);color:var(--red)}
.plans{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:24px;margin:8px 0 10px}
.plan{background:var(--panel);border-top:3px solid var(--strong);padding:16px 18px 6px}
.plan h4{margin:0;font:600 14px/1.4 var(--sans);color:var(--dim)}
.pick{font:600 clamp(22px,2.4vw,28px)/1.2 var(--serif);letter-spacing:-.015em;margin:6px 0 12px;word-break:keep-all}
.plan dl{margin:0}
.plan dl div{display:grid;grid-template-columns:7.5em minmax(0,1fr);gap:12px;padding:9px 0;border-top:1px solid color-mix(in srgb,var(--ink) 13%,transparent)}
.plan dt{font-size:13px;font-weight:600;color:var(--dim)}
.plan dd{margin:0;font-size:15px;word-break:keep-all}
.impact{display:block;font-size:14px;color:var(--dim);margin-top:4px}
ul.plain{padding-left:20px;margin:0 0 12px}
ul.plain li{margin:6px 0;font-size:15px}
footer{margin-top:48px;padding-top:12px;border-top:1px solid var(--strong);font-size:13px;color:var(--faint)}
@media(max-width:900px){.headgrid{grid-template-columns:minmax(0,1fr)}.compare{grid-template-columns:minmax(0,1fr)}.plans{grid-template-columns:minmax(0,1fr)}[data-required=summary-body]{grid-template-columns:minmax(0,1fr)}.kpi{grid-auto-rows:auto}}
@media(max-width:600px){.chart svg{min-width:820px}}
@media(max-width:700px){.flow{grid-template-columns:minmax(0,1fr)}.flow-node{border-right:0;margin-right:0;border-bottom:1px solid var(--rule)}}
@media(max-width:600px){table{font-size:13px}th,td{padding:6px 8px 6px 0}.tab{font-size:14px;padding:13px 10px 12px}}
"""

# ── 표 ───────────────────────────────────────────────────────────────
fam_tbl = table(["전략", "비용 0.12%p", "비용 0.3%p", "판정"],
    [[n, f"{a:.1f}%", f"{b:.1f}%", j] for (n, a, b), j in zip(FAMS, ["기준선", "최고 후보(2023~24 에 강함)", "+0~2%p, 들쭉날쭉", "XRP 단독과 비슷",
                                                                 "박스보다 낮음", "효과 없음", "비용·환율에 매우 민감", "수익 낮고 MDD −13.9%"])], num=(1, 2))
year_tbl = table(["후보 (비용 0.12%p, 실계좌 / 환율 제외)"] + [str(y) for y in range(2023, 2027)],
    [[f"{r['coin']} {r['N']}일 P{int(r['lo']*100)}→P{int(r['hi']*100)}"] + [f"{yr(r, 0.12, y)['real']:.1f} / {yr(r, 0.12, y)['hedged']:.1f}" for y in range(2023, 2027)] for r in (A_btc, A_xrp, A_eth)],
    num=(1, 2, 3, 4))
lev_tbl = table(["레버리지", "필요 자본", "30일 P30→P70 (0.12)", "30일 P30→P80 (0.3)", "95% 정리 (검증)"],
    [[f"{L}배", f"{1 + 1 / L:.2f}배", f"{lev[(0.12, L, 30, 0.3, 0.7)]['test']['real']:.1f}%", f"{lev[(0.3, L, 30, 0.3, 0.8)]['test']['real']:.1f}%",
      f"{lev[(0.12, L, 30, 0.3, 0.7)]['test'].get('stops', 0)}회"] for L in (3, 6, 8, 10)], num=(1, 2, 3, 4))
import statistics as st_
sb = lambda N, c: statistics_med([r["test"]["real"] for r in short if r["N"] == N and r["cost"] == c])
def statistics_med(a): return st_.median(a)
box_tbl = table(["박스 기간", "검증 중앙값 (0.12)", "검증 중앙값 (0.3)", "판정"],
    [[f"{N}일", f"{sb(N, 0.12):.1f}%", f"{sb(N, 0.3):.1f}%", j] for N, j in ((7, "과적합 — 학습 45%대 → 검증 붕괴"), (14, "비용에 흔들림"), (21, "양호"), (30, "가장 견고"), (45, "견고"))], num=(1, 2))
fxm_rows = []
for rn in ("A 30일 P30→P70", "A 60일 P20→P80", "B z 24h k1.0 x1.0", "B z 72h k1.0 x1.0"):
    for seg in sorted({r["seg"] for r in fxm}):
        h = next(r for r in fxm if r["fx"] == "1시간" and r["rule"] == rn and r["seg"] == seg and r["cost"] == 0.12)
        mm = next(r for r in fxm if r["fx"] == "1분" and r["rule"] == rn and r["seg"] == seg and r["cost"] == 0.12)
        fxm_rows.append([rn, seg, f"{h['real']:.1f}%", f"{mm['real']:.1f}%", f"{mm['real'] - h['real']:+.1f}"])
fxm_tbl = table(["전략", "구간", "1시간 환율", "1분 환율", "차이(%p)"], fxm_rows, num=(2, 3, 4))
ub = sorted(usdt_b["usdt_box"], key=lambda r: -r.get("real", -99))
usdt_rows = [[f"USDT {r['N']}일 P{int(r['lo']*100)}→P{int(r['hi']*100)}", f"{r['cost']}%p", f"{r['real']:.1f}%", f"{r['per_year']:.0f}회", f"{r['worst']:.2f}%"] for r in ub[:3]]
usdt_rows += [[f"BTC 헤지 {r['N']}일 P{int(r['lo']*100)}→P{int(r['hi']*100)} (6배)", f"{r['cost']}%p", f"{r['real']:.1f}%", f"{r['per_year']:.0f}회", f"MDD {r['mdd_real']:.1f}%"] for r in usdt_b["btc_box_same_period"] if r["N"] == 30 and r["lo"] == 0.3]
usdt_tbl = table(["전략 (Bithumb, 2024-01 ~ 2026-12)", "비용", "실계좌 연", "연 거래", "최악 / MDD"], usdt_rows, num=(2, 3, 4))
wfm = {c: [o for o in wf if o["cost"] == c] for c in (0.12, 0.3)}
wf_tbl = table(["연도", "직전 3년 선택 (0.12)", "고정 30일 P30→P80 (0.12)", "고정 (0.3)"],
    [[o["year"], f"{o['pick_test']:.1f}%", f"{o['fixed_test']:.1f}%", f"{next(p for p in wfm[0.3] if p['year'] == o['year'])['fixed_test']:.1f}%"] for o in wfm[0.12]], num=(0, 1, 2, 3))
w2526 = {(r["coin"], r["N"], r["w"], r["cost"]): r for r in width}
recent_tbl = table(["조합", "2025~26 (0.12)", "2025~26 (0.3)", "2023~26 (0.12)"],
    [[f"{c} {N}일 P30→P80", f"{w2526[(c, N, 0, 0.12)]['y2025_26']['real']:.1f}%", f"{w2526[(c, N, 0, 0.3)]['y2025_26']['real']:.1f}%", f"{w2526[(c, N, 0, 0.12)]['test']['real']:.1f}%"]
     for c, N in (("BTC", 30), ("BTC", 60), ("XRP", 30), ("XRP", 60))], num=(1, 2, 3))
spk = sec["spike_reversion"]; exu = sec["execution_upside"]
spike_rows = [[f"−{s['x']:.2f}%p", f"{s['T']}초", f"{s['per_day']:.0f}회", f"{s['gross_mean']:.3f}%p", pct(s["win_0.12"])] for s in spk if s["T"] == 600]
spike_tbl = table(["10분 평균 대비 이탈", "최대 보유", "하루 기회", "거래당 이익(비용 전)", "0.12%p 초과 비율"], spike_rows, num=(2, 3, 4))
xvy = xv["yearly"]
xv_med = xv["dist"]

# 현재 기대 범위
cur_lo = min(w2526[("BTC", 30, 0, 0.3)]["y2025_26"]["real"], w2526[("BTC", 60, 0, 0.3)]["y2025_26"]["real"])
cur_hi = max(w2526[("BTC", 30, 0, 0.12)]["y2025_26"]["real"], w2526[("BTC", 60, 0, 0.12)]["y2025_26"]["real"])
body = f"""
<nav class="topnav" aria-label="목차"><div class="navin"><span class="tab">김프 리서치</span><div id="toc">
<a href="#summary">요약</a><a href="#flow">계산 방법</a><a href="#rules">추천 규칙</a><a href="#findings">발견 12건</a><a href="#compare">구조 비교</a><a href="#actions">할 일</a><a href="#verify">검증</a></div></div></nav>
<main>
<header class="head">
  <div class="headgrid">
    <div>
      <h1>김프 매매는 30~60일 박스가 가장 견고하고, 지금 국면의 기대는 연 {cur_lo:.0f}~{cur_hi:.0f}%다</h1>
      <div class="verdict" data-required="verdict"><ul>
        <li><b>기본 전략</b>은 분 단위 박스 평균회귀(직전 30~60일 P30→P80, 95% 정리)다. 2023~26 검증 연 20~25%(비용 0.12%p)지만 2025~26 은 BTC 기준 연 {cur_lo:.0f}~{cur_hi:.0f}%로 내려왔다.</li>
        <li><b>가장 큰 레버는 비용</b>이다. 왕복 0.3→0.12%p 면 연 +5%p. 그다음이 XRP 병행(+5%p, 2023~24 에 집중)과 1초 감시 체결(+1.5~2.5%p).</li>
        <li><b>레버리지</b>는 같은 자본으로 사는 빗썸 매수금액만 바꿔 3배 이후 수익금이 평탄하다. 그래서 <b>수동은 BTC 3배, 자동은 BTC 4배 + XRP 3배</b>를 채택한다(F12).</li>
        <li><b>김프는 테더(달러) 프리미엄</b>이다(상관 {teth['corr_kimp_tether']:.3f}). 선물 없이 원화로 USDT 를 사고파는 것도 같은 기회를 잡는다.</li>
      </ul></div>
    </div>
    <div class="kpi">
      <div><b>{A_btc['test_0.12']['real']:.1f}%</b><span>BTC 30일 박스, 검증 2023~ 연 수익(비용 0.12%p)</span></div>
      <div><b>{A_xrp['test_0.12']['real']:.1f}%</b><span>XRP 60일 박스, 같은 조건</span></div>
      <div><b class="hot">{cur_lo:.0f}~{cur_hi:.0f}%</b><span>2025~26 국면 BTC (비용 0.3~0.12%p)</span></div>
      <div><b>{M3b['profit_won'] / 1e4:,.0f}만</b><span>채택한 수동안(BTC 3배)의 2025~ 연 수익금, 자본 1억 원</span></div>
    </div>
  </div>
  {ch_fam}
  <div class="meta" data-required="meta">
    <div><b>저장소</b><span>premium-spread</span></div><div><b>브랜치</b><span>{branch} @ {sha}</span></div>
    <div><b>분석일</b><span>{today}</span></div><div><b>데이터</b><span>1분봉 약 3,330만 개, 1초봉 약 1,040만 개</span></div>
    <div><b>수익률 기준</b><span>자본 대비 연 %, 실계좌</span></div>
  </div>
</header>

<section id="summary">
  <h2>무엇을 시험했고 무엇이 통했나</h2>
  <div class="stat-row" data-required="stats">
    <button class="stat" data-sev="crit" aria-pressed="false"><span class="n">0</span><span class="l">치명</span></button>
    <button class="stat" data-sev="high" aria-pressed="false"><span class="n">5</span><span class="l">높음</span></button>
    <button class="stat" data-sev="med" aria-pressed="false"><span class="n">4</span><span class="l">보통</span></button>
    <button class="stat" data-sev="low" aria-pressed="false"><span class="n">0</span><span class="l">낮음</span></button>
    <button class="stat" data-sev="info" aria-pressed="false"><span class="n">3</span><span class="l">정보</span></button>
  </div>
  <p class="sevmap">심각도는 매매 판단에 미치는 무게다 — 높음: 전략 선택을 바꾸는 사실, 보통: 성과를 늘리거나 깎는 조건, 정보: 근거 기록·효과 없던 시도. 수익률은 모두 <b>자본 대비 연 %</b>(자본 = 한국 진입금 × (1 + 1/레버리지)), 실계좌(USDT 증거금 환율까지 포함)다. 빗썸 매수금액 대비 수익률과 1억 원 기준 수익금·리스크 효율은 F6 에 따로 정리했다. 진입·정리는 기존 표현대로 "정리"를 쓴다.</p>
  <div data-required="summary-body">
    <p><b>무엇을 시험했나:</b> 박스 백분위, 이동평균 z-score, 분할 진입, 펀딩 필터, 계속 보유, 레버리지 3~10배, 이익 끌고 가기 정리, 환율 해상도(1시간·1분), 4개 코인 단독·포트폴리오·로테이션, 업비트↔Bithumb 차익, 테더 김프, USDT 직접 매매, 1초 미시구조. 모두 같은 엔진(다음 분 체결, 6배 95% 정리, 펀딩·환율 포함)으로 2020-04~2022 학습 / 2023~2026 검증했다.</p>
    <p><b>무엇이 통했나:</b> 30~60일 분 단위 박스(BTC·XRP), 낮은 비용, 1초 체결 개선. <b>무엇이 안 통했나:</b> 초 단위 순간 이탈 매매, 거래소 간 차익, 테더 김프 신호, 펀딩·폭 필터, 분할 진입, 7~14일 짧은 박스, 8배 이상 레버리지.</p>
  </div>
</section>

<section id="flow">
  <h2>모든 전략을 같은 엔진으로 계산했다</h2>
  <div data-required="flow"><div class="flow">
    <div class="flow-node"><div class="t">데이터 수집 (이어받기 가능)</div><div class="loc">{loc("fetch_multi.py", "def korea(", 24)}</div>
      <div class="d">Bithumb BTC·ETH·XRP·SOL·USDT, 업비트 BTC·USDT 1분봉, Binance 선물 BTC·ETH·XRP·SOL 1분봉(2020-01~), 업비트 BTC·Binance 현물 BTC 1초봉(2026-09~), 1분 환율(2020-04~2023-11, 나머지 수집 예약), 코인별 펀딩.</div></div>
    <div class="flow-arrow">↓</div>
    <div class="flow-node"><div class="t">공통 엔진 — 손익과 체결</div><div class="loc">{loc("lab.py", "def run_rule(", 24)}</div>
      <div class="d">진입/정리 신호 → 다음 분 종가 체결, 최대 보유 60일, 6배 95% 정리. 손익 = 앱 공식 + USDT 증거금 환율 재평가 + 펀딩 − 비용.</div></div>
    <div class="flow-arrow">↓</div>
    <div class="flow-node"><div class="t">전략군 비교 · 견고성 검증</div><div class="loc">docs/work/kimp-box-range-analysis/lab_btc.py:1-120</div>
      <div class="d">학습 구간에서 고르고 검증 구간에서 확인, 주변 파라미터·롤링 선택·비용 0.12/0.3%p·연도별 분해.</div></div>
  </div></div>
</section>

<section id="rules">
  <h2>추천 규칙은 30~60일 박스 평균회귀</h2>
  <div data-required="rules">
    <h3>전략군 검증 성과 (2023-01~2026-12)</h3>
    {fam_tbl}
    <h3>추천 규칙 — 박스 평균회귀</h3>
    {table(["단계", "규칙"], [
      ["기준선", "매일 KST 00:00, 직전 N일(30 또는 60일) 분 단위 김프의 P30 · P80"],
      ["진입", "김프 &lt; P30 → 한국 현물 매수 + Binance 선물 Short 같은 수량(6배)"],
      ["정리", "김프 ≥ P80, 또는 60일 경과, 또는 선물가가 진입가 대비 +15.4%(6배 강제청산선의 95%)"],
      ["체결", "신호 다음 분(1초 감시면 그 분 안의 좋은 가격)"],
      ["코인", "BTC 기본, XRP 병행 검토(국면 의존)"],
    ])}
    <h3>박스 기간별 견고성 (BTC, 검증 중앙값)</h3>
    {box_tbl}
  </div>
</section>

<section id="findings">
  <h2>발견 사항 12건</h2>
  <div id="findingList" data-required="findings">

    <article class="finding high" data-sev="high">
      <h3><span class="id">F1</span><span class="badge high">높음</span>비용이 가장 큰 레버다 — 0.3%p → 0.12%p 면 연 +5%p, 잦은 매매 전략은 부호가 바뀐다</h3>
      <p class="locline">{loc("lab.py", "def pnl(", 6)}</p>
      {code("lab.py", "def pnl(", 6, "손익 공식 — 비용은 거래마다 한 번")}
      <div class="field"><span class="k">실패 시나리오 (실제 데이터)</span><div class="scenario"><ol>
        <li>z-score(반감기 24시간, k1.0) 전략을 시장가 위주로 운용(왕복 0.3%p). 연 {te(B,'0.3')['per_year']:.0f}회 거래</li>
        <li>같은 전략이 비용 0.12%p 에선 검증 연 {te(B,'0.12')['real']:.1f}%</li>
        <li class="then">비용 0.3%p 에선 연 {te(B,'0.3')['real']:.1f}%, MDD {te(B,'0.3')['mdd_real']:.1f}% — 이익이 전부 수수료로 나간다</li></ol></div></div>
      <div class="field"><span class="k">근거</span><p>박스 BTC 30일 P30→P80: {A_btc['test_0.12']['real']:.1f}% → {A_btc['test_0.3']['real']:.1f}%, XRP 60일: {A_xrp['test_0.12']['real']:.1f}% → {A_xrp['test_0.3']['real']:.1f}%. Bithumb 쿠폰(0.04%)·Binance 지정가(0.02%)면 0.12%p 근처가 가능하다 <span class="badge guess">추정 — 실제 수수료 등급 미확인</span>.</p></div>
    </article>

    <article class="finding high" data-sev="high">
      <h3><span class="id">F2</span><span class="badge high">높음</span>김프는 테더(달러) 프리미엄이다 — 선물 없는 USDT 직접 매매가 같은 기회를 잡는다</h3>
      <p class="locline">{loc("lab_tether.py", "R[\"corr_kimp_tether\"]", 1)}</p>
      {usdt_tbl}
      <div class="field"><span class="k">실패 시나리오</span><div class="scenario"><ol>
        <li>"테더 김프"(BTC 원화가 ÷ (Binance가 × USDT 원화가))로 박스를 그려 매매</li>
        <li>이 값은 P5~P95 가 {teth['tether_kimp_dist']['5']:.2f}~{teth['tether_kimp_dist']['95']:.2f}% 뿐이라 잡음이 신호가 된다</li>
        <li class="then">연 수만 회 거래로 대손실 — 김프의 거의 전부는 테더 프리미엄(공식 김프와 상관 {teth['corr_kimp_tether']:.3f})이기 때문</li></ol></div></div>
      <div class="field"><span class="k">근거</span><p>USDT 직접 매매는 거래소 하나, 체결 2번, 선물·강제청산·증거금 없음, 자본 1배다. 대신 Short 펀딩 수입이 없어 펀딩이 높던 2024 년이 포함된 3년 기준 BTC 헤지보다 연 약 6%p 낮고, 펀딩이 낮은 국면(업비트 2025~26)에선 차이가 2%p 안팎이다. 두 방식 모두 달러 Long 이라 환율 위험은 같다.</p></div>
    </article>

    <article class="finding high" data-sev="high">
      <h3><span class="id">F3</span><span class="badge high">높음</span>2025~26 국면은 모든 후보가 약하다 — 기대치는 연 10% 안팎으로</h3>
      <p class="locline">{loc("lab_final.py", "for y in range(2021, 2027):", 5)}</p>
      {ch_year}
      {year_tbl}
      {recent_tbl}
      <div class="field"><span class="k">실패 시나리오</span><div class="scenario"><ol>
        <li>2023~26 검증 평균(XRP 60일 {A_xrp['test_0.12']['real']:.1f}%)을 그대로 자동화 기대수익으로 잡는다</li>
        <li>2025 년 같은 국면이 오면 XRP 60일은 연 {yr(A_xrp,0.12,2025)['real']:.1f}% (환율 제외 {yr(A_xrp,0.12,2025)['hedged']:.1f}%)</li>
        <li class="then">기대의 1/6 수준. 비용 0.3%p 면 연 {yr(A_xrp,0.3,2025)['real']:.1f}%</li></ol></div></div>
      <div class="field"><span class="k">근거</span><p>원인은 셋이다 — 박스가 잠잠해져 거래 수 급감(XRP 60일: 2023 연 {yr(A_xrp,0.12,2023)['per_year']:.0f}회 → 2025 {yr(A_xrp,0.12,2025)['per_year']:.0f}회), 펀딩 급감(XRP 연 14.2% → 3.5% → 0.6%, BTC 12.0 → 5.1 → 3.1%), 원화 강세. 박스 폭 필터는 도움이 안 됐다(거래만 줄고 수익도 줄음). 롤링으로 매년 다시 골라도 고정 조합과 비슷했다.</p></div>
    </article>

    <article class="finding high" data-sev="high">
      <h3><span class="id">F4</span><span class="badge high">높음</span>1초 단위 순간 이탈 매매는 개인이 할 수 없다 — 1초 데이터는 체결 개선에 쓴다</h3>
      <p class="locline">{loc("lab_sec.py", "spike = []", 22)}</p>
      {ch_ll}
      {spike_tbl}
      <div class="field"><span class="k">실패 시나리오</span><div class="scenario"><ol>
        <li>Binance 급등으로 업비트 김프가 순간 꺼질 때(10분 평균 대비 −0.1~0.5%p) 진입, 회복 시 정리</li>
        <li>업비트는 1초 안에 {ll['1']*100:.0f}%, 10초 안에 {ll['10']*100:.0f}%, 60초 안에 {ll['60']*100:.0f}% 를 따라잡는다</li>
        <li class="then">거래당 이익 0.02~0.08%p 로 최저 비용(0.12%p)도 못 넘는다 — 봇의 영역</li></ol></div></div>
      <div class="field"><span class="k">근거</span><p>대신 1분 종가 대신 그 분 안의 좋은 초에 체결하면 진입 {exu['entry_close_minus_best_med']:.3f}~{exu['entry_mean']:.3f}%p, 정리 {exu['exit_best_minus_close_med']:.3f}~{exu['exit_mean']:.3f}%p 개선(왕복 약 0.05~0.07%p). 연 30~45회 거래면 연 +1.5~2.5%p. 분 안 김프 범위 중앙값 {sec['intra_minute_range']['median']:.3f}%p.</p></div>
    </article>

    <article class="finding high" data-sev="high">
      <h3><span class="id">F12</span><span class="badge high">높음</span>수동은 BTC 3배, 자동은 BTC 4배 + XRP 3배 — 4배의 이득은 95% 정리를 양쪽 동시에 할 수 있을 때만 남는다</h3>
      <p class="locline">{loc("lab_manual.py", "def manual(", 26)}</p>
      <p class="note">자본 1억 원. 자동 = 1분 신호·95% 정리 시 양쪽 동시 정리, 비용 {CA}%p. 수동 = 정해진 확인 시각(하루 4회 09·13·18·23시, 2회 09·21시)에만 매매, 95% 정리는 Binance 예약 손절로 선물만 먼저 닫히고 빗썸 현물은 다음 확인 때 매도, 비용 {CM}%p. 강제청산선: 3배 +{M3['liq_dist']:.1f}% (정리 +{M3['stop_dist']:.1f}%), 4배 +{M4['liq_dist']:.1f}% (정리 +{M4['stop_dist']:.1f}%).</p>
      {manual_tbl}
      <div class="field"><span class="k">실패 시나리오 (실제 데이터)</span><div class="scenario"><ol>
        <li>수동으로 운용하면서 수익금을 늘리려 BTC 3배 → 4배로 올린다</li>
        <li>2023 년 이후 BTC 급등 {M4['stops']}번에 예약 손절(+{M4['stop_dist']:.1f}%)이 걸려 선물만 닫히고, 빗썸 현물은 다음 확인 때까지 헤지 없이 남는다</li>
        <li class="then">최악 거래 {man(M4['worst_won'])}(3배는 {man(M3['worst_won'])}), 그중 현물만 남은 구간에서 {man(M4['worst_gap_won'])} — 연 수익금은 오히려 {man(M3['profit_won'])} → {man(M4['profit_won'])}으로 줄었다</li></ol></div></div>
      <div class="field"><span class="k">근거</span><p><b>수동 3배 vs 4배</b>: 3배는 정리선(+{M3['stop_dist']:.1f}%)이 멀어 2023 년 이후 한 번도 닿지 않았고, 칼마 {M3['calmar']:.1f} 대 {M4['calmar']:.1f}로 3배가 낫다. 2025 년 이후만 보면 4배가 {man(M4b['profit_won'] - M3b['profit_won'])} 더 벌었지만(정리 없음) 급등 한 번이면 뒤집힌다. 수동은 거래가 연 {M3['n_year']:.0f}회로 적어 비용 영향이 작고, 2025 년 이후엔 자동과 비슷하게 번다(BTC 3배 {man(M3b['profit_won'])} vs 자동 {man(A3b['profit_won'])}).
      <b>자동 3배 vs 4배</b>: BTC 는 4배가 {man(A4['profit_won'] - A3['profit_won'])}(2023~) · {man(A4b['profit_won'] - A3b['profit_won'])}(2025~) 더 벌고 칼마는 {A3['calmar']:.1f} 대 {A4['calmar']:.1f}로 같다. 대가는 95% 정리 {A4['stops']}회와 최악 거래 {man(A4['worst_won'])}(3배 {man(A3['worst_won'])}). XRP 는 4배로 올리면 정리가 {X3['stops']} → {X4['stops']}회로 늘어 이득({man(X4['profit_won'] - X3['profit_won'])})보다 꼬리가 커서 3배를 둔다.
      <b>XRP 는 자동 전용</b>: 김프가 빠르게 움직여 수동 하루 4회로는 연 {man(XM3['profit_won'])}(자동 {man(X3['profit_won'])})뿐이다.</p></div>
    </article>

    <article class="finding med" data-sev="med">
      <h3><span class="id">F5</span><span class="badge med">보통</span>XRP 는 김프가 더 크게 출렁여 검증 평균 BTC 보다 연 +5%p — 단, 2023~24 에 몰린 국면 의존 우위</h3>
      <p class="locline">{loc("lab_multi.py", "def portfolio(", 27)}</p>
      {ch_curve}
      <div class="field"><span class="k">실패 시나리오</span><div class="scenario"><ol>
        <li>검증 평균만 보고 BTC 를 버리고 XRP 만 운용</li>
        <li>2025~26 국면에서 XRP 60일은 {w2526[('XRP',60,0,0.12)]['y2025_26']['real']:.1f}%, BTC 30일은 {w2526[('BTC',30,0,0.12)]['y2025_26']['real']:.1f}%</li>
        <li class="then">최근 국면에선 BTC 가 더 낫다. 한 코인에 걸지 말고 둘 다 감시하는 편이 안전하다</li></ol></div></div>
      <div class="field"><span class="k">근거</span><p>XRP 는 단독 8개 조합 전부 BTC 보다 높았다(검증, 비용 0.12). 4코인 포트폴리오(슬롯 1, 60일 P30→P80)는 {P1[0.12]['real']:.1f}% / {P1[0.3]['real']:.1f}%. BTC·ETH·XRP 로테이션은 δ0.6~1.2 에서 {min(rot_rng[0.12]):.1f}~{max(rot_rng[0.12]):.1f}%(0.12) — XRP 단독 대비 +0~2%p 로 선택 사항. SOL 은 학습 최고·검증 최저로 제외.</p></div>
    </article>

    <article class="finding med" data-sev="med">
      <h3><span class="id">F6</span><span class="badge med">보통</span>레버리지는 '같은 자본으로 사는 빗썸 매수금액'만 바꾼다 — 수익금은 3배 이후 거의 평탄, 리스크 효율은 3~10배가 같다</h3>
      <p class="locline">{loc("lab.py", "liq = 1 / L - 0.005; stop_r = 0.95 * liq", 1)}</p>
      <p class="note"><b>두 수익률 기준.</b> 매수금액 대비 = 손익 ÷ 빗썸 매수금액(흔히 말하는 "김프 5% 수익"). 자본 대비 = 손익 ÷ (빗썸 매수금액 + Binance 증거금). 같은 자본 1억 원으로 살 수 있는 매수금액은 1억 × L/(L+1) — 1배 5,000만, 3배 7,500만, 6배 8,571만, 10배 9,091만. 리스크는 일별 평가 손익(열린 포지션 포함) 기준. 검증 2023-01~2026-12, 비용 0.12%p. 이 표는 1분 환율(2023-11 까지)을 써서 요약 카드(1시간 환율, BTC 6배 {A_btc['test_0.12']['real']:.1f}%)와 0.5%p 안팎 다르다.</p>
      {cap_tbl}
      {ch_cap}
      <div class="field"><span class="k">실패 시나리오 (실제 데이터)</span><div class="scenario"><ol>
        <li>"매수금액의 몇 %" 로 생각하고 수익금을 늘리려 6배 → 10배로 올린다</li>
        <li>빗썸 쪽은 현금 100%가 필요해 같은 1억으로 사는 매수금액은 {man(CB(6)['notional_won'])} → {man(CB(10)['notional_won'])} (+6%)뿐이다</li>
        <li class="then">연 수익금은 {man(CB(6)['profit_won'])} → {man(CB(10)['profit_won'])}로 거의 그대로인데 95% 정리는 {CB(6)['stops']} → {CB(10)['stops']}회, 강제청산까지 거리는 +15.4% → +9.0% 로 짧아진다 — 1분 안 급등이면 95% 정리 전에 강제청산될 여지도 커진다</li></ol></div></div>
      <div class="field"><span class="k">근거</span><p>매수금액 대비 수익률은 레버리지와 거의 무관하다(BTC {CB(1)['ret_notional']:.1f}~{max(CB(L)['ret_notional'] for L in (1, 2, 3, 4, 5, 6, 8, 10)):.1f}%). 금액이 늘어나는 건 증거금이 줄어 같은 자본으로 더 많이 사기 때문이고, 그 효과는 3배에서 이미 6배의 {CB(3)['profit_won'] / CB(6)['profit_won'] * 100:.0f}% 다. 리스크 효율(샤프 {CB(3)['sharpe']:.1f} vs {CB(6)['sharpe']:.1f}, 칼마 {CB(3)['calmar']:.1f} vs {CB(6)['calmar']:.1f})은 3배부터 평탄하다. 차이는 꼬리에 있다: 3배는 95% 정리 {CB(3)['stops']}회·최악 거래 {man(CB(3)['worst_won'])}, 6배는 {CB(6)['stops']}회·{man(CB(6)['worst_won'])}(급등 순간 정리). 반대로 레버리지가 높을수록 Binance 에 두는 돈이 줄어 거래소 위험은 작아진다. 수익금 최대는 XRP 60일 10배({man(CP[('XRP 60일', 10, 0.12, '2023~')]['profit_won'])}), 리스크 대비 최고는 XRP 5~6배(칼마 {CP[('XRP 60일', 6, 0.12, '2023~')]['calmar']:.1f}) — 단 2024 이후만 보면 BTC 가 앞선다(아래 비교).</p></div>
      <p class="note"><b>같은 기간(2024-01-11~) 모든 구조 비교</b> — 1억 원, 비용 0.12%p.</p>
      {com_tbl}
    </article>

    <article class="finding med" data-sev="med">
      <h3><span class="id">F7</span><span class="badge med">보통</span>환율 해상도는 박스엔 거의 무관, 잦은 매매(z-score)엔 연 +4~6%p</h3>
      <p class="locline">{loc("lab.py", "def fx_series(", 10)}</p>
      {fxm_tbl}
      <div class="field"><span class="k">실패 시나리오</span><div class="scenario"><ol>
        <li>정각 사이 환율을 보간해 백테스트하면 박스도 연 +3~7%p 로 보였다</li>
        <li>실제 1분 환율로 다시 보면 박스는 ±2%p</li>
        <li class="then">보간은 미래 환율을 미리 쓴 착시였다. z-score 만 실제로 개선됐다</li></ol></div></div>
      <div class="field"><span class="k">근거</span><p>1분 환율은 2020-04~2023-11 만 확보(Twelve Data 일일 한도). 나머지는 다음 날 자동 수집이 예약돼 있고, z-score 의 2023-11 이후 검증은 그 뒤에 확정한다 <span class="badge guess">추정 — 검증 구간 일부만 확인</span>.</p></div>
    </article>

    <article class="finding med" data-sev="med">
      <h3><span class="id">F11</span><span class="badge med">보통</span>USDT 매수 + 국내 달러선물 매도는 연 7%대로 고르지만 낮다 — 헤지가 원화 약세 이익까지 지운다</h3>
      <p class="locline">{loc("lab_usdfut.py", "def pnl(", 10)}</p>
      <p class="note">테더 프리미엄 30일 P30→P80, 정각 판단(2024~ 환율이 1시간 종가뿐), 선물가 ≈ 현물 환율, 캐리(한미 금리차) 연 1.5%, 자본 = 매수금액 × 1.1(증거금·일일 정산 여유), 비용 0.12%p.</p>
      {fut_tbl}
      <div class="field"><span class="k">실패 시나리오 (실제 데이터)</span><div class="scenario"><ol>
        <li>환율 위험을 없애면 더 안전하고 더 벌 것이라 보고 USDT 매수와 함께 달러선물을 판다</li>
        <li>2024 년 원화 약세(환율 상승)로 USDT 가 얻던 이익을 선물 손실이 그대로 지우고, 금리차 캐리와 정규장 제약이 더해진다</li>
        <li class="then">Bithumb 연 {F11r['hedged']:.1f}% — 같은 시각 미헤지 {F11r['unhedged']:.1f}%, 같은 기간 BTC 헤지 박스 6배 {CP[('BTC 30일', 6, 0.12, '2024-01-11~')]['ret_capital']:.1f}% 보다 낮다</li></ol></div></div>
      <div class="field"><span class="k">근거</span><p>장점은 연도별로 고르다는 것(2025 년에 BTC·XRP 박스보다 덜 무너짐)과 코인 선물·강제청산·해외 거래소가 없다는 것. 캐리 1.0↔2.0% 차이는 연 0.5%p, 거래시간 제한은 1~2%p 뿐이고, BTC 박스와의 차이 대부분은 판단 해상도(분 vs 정각)다. 분 단위 24시간 '환율 제외' 값 15.3% 는 1시간 환율 시차 착시가 섞였을 수 있어, 1분 환율 수집 뒤 LAB_RES=minute 로 다시 확인한다 <span class="badge guess">추정 — 분 단위 미검증</span>. 보유 중 환율이 최대 {F11r['max_fx_up']:.1f}% 올라 선물 일일 정산 현금이 그만큼 필요하다. 달러선물 1계약 = 1만 달러, 개인 파생상품 요건·세금은 확인하지 않았다.</p></div>
    </article>

    <article class="finding info" data-sev="info">
      <h3><span class="id">F8</span><span class="badge info">정보</span>효과가 없던 시도들</h3>
      <p class="locline">{loc("lab_xvenue.py", "def run(", 20)}</p>
      {table(["시도", "결과"], [
        ["업비트↔Bithumb BTC 가격차 재고 회전", f"가격차 중앙 {xv_med['50']:.3f}%, P5~P95 {xv_med['5']:.2f}~{xv_med['95']:.2f}% — 모든 조합 거래당 −0.12~−0.15%p"],
        ["테더 김프로 박스 신호", "잡음 매매 — 연 수만 회, 대손실"],
        ["펀딩비 양수일 때만 진입", "박스와 같거나 낮음"],
        ["박스 폭 ≥ 0.8~1.5%p 일 때만 진입", "거래만 줄고 수익도 줄음"],
        ["분할 진입(3단)", f"{te(Cg,'0.12')['real']:.1f}% — 박스보다 낮음"],
        ["계속 보유(펀딩 수취)", f"{te(Don,'0.12')['real']:.1f}%, MDD {te(Don,'0.12')['mdd_real']:.1f}%"],
        ["7~14일 짧은 박스", "학습 연 45%대 → 검증 붕괴(비용 0.3 에서 7일 중앙 −7.7%)"],
        ["이익 끌고 가기 정리(고점 −0.1~0.4%p)", "±0.5%p"],
        ["환율 급락 시 조기 정리 보조", "60일 +1~1.5%p, 30일 무효"],
      ])}
      <div class="field"><span class="k">근거</span><p>모두 같은 엔진·같은 기간으로 비교했다. 결과 JSON 은 lab_*_results.json 에 있다.</p></div>
    </article>

    <article class="finding info" data-sev="info">
      <h3><span class="id">F9</span><span class="badge info">정보</span>고른 조합은 우연이 아니다 — 롤링 선택·주변 조합에서도 유지</h3>
      <p class="locline">{loc("lab_wf.py", "for Y in (2023, 2024, 2025, 2026):", 8)}</p>
      {wf_tbl}
      <div class="field"><span class="k">근거</span><p>매년 직전 3년으로 다시 골라도 고정 조합과 ±1~2%p. 박스 21~45일은 검증 중앙값이 비슷하게 높다. 다만 2023~26 을 보고 고른 "사후 최고"는 평균보다 4~5%p 높게 나오는 착시가 있다.</p></div>
    </article>

    <article class="finding info" data-sev="info">
      <h3><span class="id">F10</span><span class="badge info">정보</span>데이터 보존과 범위</h3>
      <p class="locline">docs/work/kimp-box-range-analysis/README.md:14-28</p>
      {table(["데이터", "범위", "비고"], [
        ["1분봉 (Bithumb BTC·ETH·XRP·SOL·USDT, 업비트 BTC·USDT, Binance 선물 4종)", "2020-01 ~ 2026-12 (SOL 2021-08~, USDT 2023-12~/2024-12~)", "약 509MB"],
        ["1초봉 (업비트 BTC, Binance 현물 BTC)", "2026-09-01 ~ 2026-12-01", "약 159MB, 업비트는 3개월만 제공"],
        ["1분 환율 (Twelve Data)", "2020-04-06 ~ 2023-11-13", "나머지 자동 수집 예약"],
        ["펀딩비 (BTC·ETH·XRP·SOL)", "2019-09 ~ 2026-12", ""],
      ])}
      <div class="field"><span class="k">근거</span><p>원시 데이터는 ~/.local/share/premium-spread/kimp-box-range-analysis/data/ 에 보존(약 690MB). 저장소에는 스크립트·결과 JSON·노트(research_notes.md)만 둔다.</p></div>
    </article>
  </div>
</section>

<section id="compare">
  <h2>BTC 헤지와 USDT 직접 매매는 같은 기회를 잡는다</h2>
  <p class="note">같은 기회(테더 프리미엄의 출렁임)를 잡는 두 구조. 2024-01~2026-12 Bithumb.</p>
  <div data-required="compare"><div class="compare">
    <div class="pane good"><h4><span>BTC 헤지 (현물 + 선물 6배)</span><span class="p">lab.py:{ln("lab.py", "def run_rule(")}</span></h4>
<pre>실계좌 연      {next(r for r in usdt_b['btc_box_same_period'] if r['N']==30 and r['lo']==0.3 and r['cost']==0.12)['real']:.1f}% (비용 0.12)
필요 자본      진입금 × 1.17
체결           4번 (두 거래소)
펀딩 수입      있음
강제청산       있음 (95% 정리로 관리)</pre>
      <div class="why">수익이 더 높다(펀딩). 대신 선물 계좌·증거금·강제청산 관리가 필요하다.</div></div>
    <div class="pane good"><h4><span>USDT 직접 매매</span><span class="p">lab_usdt.py:{ln("lab_usdt.py", "def run(")}</span></h4>
<pre>실계좌 연      {ub[0]['real']:.1f}% (비용 {ub[0]['cost']})
필요 자본      진입금 × 1.0
체결           2번 (거래소 하나)
펀딩 수입      없음
강제청산       없음</pre>
      <div class="why">단순·안전하다. 펀딩이 낮은 국면에선 차이가 2%p 안팎으로 좁혀진다.</div></div>
  </div></div>
</section>

<section id="actions">
  <h2>지금 할 일: 기본 전략을 채택하고, 운용 방식에 맞춰 레버리지를 고른다</h2>
  <div data-required="actions">
  <p class="note"><b>채택한 기본 전략</b> — 매일 KST 00:00 에 직전 N일(BTC 30일, XRP 60일) 분 단위 김프의 P30·P80 을 다시 계산한다. 김프 &lt; P30 이면 빗썸 현물 매수 + Binance 선물 Short 같은 수량으로 진입, 김프 ≥ P80 이거나 60일이 지나면 양쪽 정리, 선물가가 강제청산선의 95% 에 닿으면 양쪽 정리. 금액은 자본 1억 원 기준.</p>
  <div class="plans">
    <div class="plan">
      <h4>수동 운용 · 지금 바로</h4>
      <p class="pick">BTC 30일 박스 · 3배</p>
      <dl>
        <div><dt>자본 배분</dt><dd>빗썸 {man(M3['notional_won'])} + Binance 증거금 {man(1e8 - M3['notional_won'])}</dd></div>
        <div><dt>확인</dt><dd>하루 4회(09·13·18·23시). 확인할 때 김프가 P30 아래면 진입, P80 이상이면 정리</dd></div>
        <div><dt>안전장치</dt><dd>진입 직후 Binance 예약 손절을 진입가 +{M3['stop_dist']:.1f}% 에 건다(강제청산 +{M3['liq_dist']:.1f}%). 2023 년 이후 발동 0회</dd></div>
        <div><dt>기대 (비용 {CM}%p)</dt><dd>연 {man(M3['profit_won'])}(2023~) · {man(M3b['profit_won'])}(2025~), 최악 거래 {man(M3['worst_won'])}</dd></div>
        <div><dt>하지 않을 것</dt><dd>4배(최악 거래 {man(M4['worst_won'])}, 수익금도 감소), XRP(수동으로는 연 {man(XM3['profit_won'])})</dd></div>
      </dl>
    </div>
    <div class="plan">
      <h4>자동 운용 · 봇 완성 뒤</h4>
      <p class="pick">BTC 4배 + XRP 3배 · 자본 반반</p>
      <dl>
        <div><dt>자본 배분</dt><dd>BTC 5,000만(빗썸 {man(5e7 * 4 / 5)}) · XRP 5,000만(빗썸 {man(5e7 * 3 / 4)}), 서로 독립 운용</dd></div>
        <div><dt>실행</dt><dd>1분 신호, 1초 감시로 그 분 안 지정가 체결, 95% 정리는 양쪽 동시</dd></div>
        <div><dt>안전장치</dt><dd>BTC 정리 +{A4['stop_dist']:.1f}%, XRP 정리 +{X3['stop_dist']:.1f}% — 봇이 양쪽을 같은 분에 닫는다. 예약 손절은 봇 장애 대비로만 강제청산선 직전에 둔다</dd></div>
        <div><dt>기대 (비용 {CA}%p)</dt><dd>연 {man(combo('2023~', 'profit_won'))}(2023~) · {man(combo('2025~', 'profit_won'))}(2025~)</dd></div>
        <div><dt>보수안</dt><dd>BTC 도 3배: 연 수익금 {man(A4['profit_won'] - A3['profit_won'])} 감소(2023~), 최악 거래 {man(A4['worst_won'])} → {man(A3['worst_won'])}, 95% 정리 {A4['stops']} → {A3['stops']}회</dd></div>
      </dl>
    </div>
  </div>
  <h3>순서</h3>
  <ol class="actions">
    <li><b>수동안으로 시작한다.</b> BTC 3배, 하루 4회 확인, 진입 즉시 예약 손절. 4배는 쓰지 않는다. <span class="impact">근거: F12 · 2025 년 이후 기대 연 {man(M3b['profit_won'])}</span></li>
    <li><b>비용을 낮춘다.</b> Bithumb 수수료 쿠폰, 양쪽 지정가 주문. 수동은 거래가 적어 영향이 작지만 자동에선 가장 큰 레버다. <span class="impact">근거: F1</span></li>
    <li><b>자동화를 만든다.</b> 1분 신호 + 1초 감시 지정가 체결 + 95% 양쪽 동시 정리. 완성되면 BTC 4배 + XRP 3배 반반으로 바꾼다. <span class="impact">근거: F4·F5·F12 · 연 +1.5~2.5%p(체결), XRP 추가</span></li>
    <li><b>선물 관리가 부담이면 USDT 직접 매매.</b> 같은 박스 규칙을 원화↔USDT 에 적용한다. <span class="impact">근거: F2 · 환율까지 지우려면 달러선물 헤지(F11, 연 7%대)</span></li>
    <li><b>잦은 매매(z-score)는 보류.</b> 1분 환율 검증 뒤 다시 본다. <span class="impact">근거: F1·F7</span></li>
  </ol>
  </div>
</section>

<section id="verify">
  <h2>검증한 것과 하지 못한 것</h2>
  <h3>실행한 것</h3>
  <ul class="plain" data-required="verify-done">
    <li>수집: fetch_multi.py(재시도 0회), fetch_fx_minute.py(일일 상한 450회로 보호, 앱 배치 몫 보존), fetch_funding_multi.py</li>
    <li>엔진 검증: 로테이션 시뮬레이터의 BTC 고정 기준선이 run_rule 결과(20.0/14.7)와 일치하는지 대조해 비용 절반 누락 버그 2건을 찾아 수정. 포트폴리오 시뮬레이터의 다중 슬롯 조기 종료 버그 수정</li>
    <li>착시 점검: 정각 환율 계단(보간·진입 금지 비교), 사후 최고 vs 롤링 선택, 학습/검증 분리, 비용 2단계</li>
    <li>자본·레버리지 비교(lab_capital.py): 6배 BTC 자본 대비 값이 기존 결과와 일치하는지 대조(2024~ {CP[('BTC 30일', 6, 0.12, '2024-01-11~')]['ret_capital']:.1f}% vs {next(r for r in usdt_b['btc_box_same_period'] if r['N'] == 30 and r['lo'] == 0.3 and r['cost'] == 0.12)['real']:.1f}%), USDT+달러선물 값이 lab_usdfut.py 와 일치. lab_usdfut.py 는 분 단위 옵션 추가 전후 결과 파일이 바이트 단위로 같음</li>
    <li>수동 운용 시뮬레이션(lab_manual.py): 자동 행은 lab_capital.py 와 같은 값(BTC 6배 2023~ {MN[('BTC', 'auto', 6, 0.12, '2023~')]['ret_cap']:.1f}%). 수동은 확인 시각에만 체결, 예약 손절 뒤 현물은 다음 확인 시각에 매도. 확인 시각을 놓치는 날·주말 습관은 반영하지 않았다</li>
  </ul>
  <h3>확인하지 못한 것 · 가정</h3>
  <ul class="plain" data-required="verify-open">
    <li><b>체결가</b> — 1분 종가(또는 1초 종가)를 체결가로 가정. 호가 깊이·슬리피지는 비용에 묶었다.</li>
    <li><b>실제 수수료</b> — 0.12/0.3%p 는 가정이다. 사용자의 실제 등급·쿠폰은 확인하지 않았다.</li>
    <li><b>강제청산 근사</b> — 6배 격리 마진, 유지증거금 0.5% 근사. 교차 마진이면 달라진다.</li>
    <li><b>1분 환율 공백</b> — 2023-11 이후는 1시간 환율. z-score 검증은 보강 예정.</li>
    <li><b>앱 1초 김프 DB</b> — 운영 서버 DB 는 접근하지 않았다(허락 필요).</li>
    <li><b>투자 조언이 아니다</b> — 과거 데이터 통계다.</li>
  </ul>
</section>
<footer data-required="footer">premium-spread · {branch}@{sha} · {today} · 읽기 전용 분석 (앱 코드 변경 없음)</footer>
</main>
"""
hover = HOVER_JS.replace("__C__", json.dumps([[c, d] for c, d in CHARTS], separators=(",", ":")))
out = f"""<!doctype html>
<html lang="ko"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>김프 수익 극대화 탐색</title><style>{EXTRA_CSS}</style></head>
<body>{body}<script>{JS}</script><script>{hover}</script></body></html>
"""
open(f"{HERE}/research.html", "w", encoding="utf-8").write(out)
print("written", len(out))
# Artifact 발행본: 스켈레톤을 벗기고(to_artifact.convert) 글꼴 링크를 더한다. research.html 은 외부 리소스 없이 둔다(검사기 조건).
sys.path.insert(0, os.path.expanduser("~/.claude/skills/analysis-report/scripts"))
from to_artifact import convert
art = convert(out).replace("</title>", "</title>\n" + FONTS_HEAD, 1)
open(f"{HERE}/research.artifact.html", "w", encoding="utf-8").write(art)
print("artifact", len(art))
