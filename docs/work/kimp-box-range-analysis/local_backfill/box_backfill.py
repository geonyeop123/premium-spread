"""premium_box_baseline 백필 — PremiumBoxCalculator 와 같은 규칙. usage: box_backfill.py verify|dry|apply
verify: 12-02 를 재계산해 저장 행과 대조. dry: 10-01~12-01 계산 결과만 출력. apply: 없는 날짜만 INSERT(IGNORE).
"""
import subprocess, sys
from datetime import date, datetime, timedelta, timezone
from decimal import Decimal, ROUND_FLOOR, ROUND_HALF_UP, getcontext

getcontext().prec = 34  # DECIMAL128
KST = timezone(timedelta(hours=9))
PAIR = ("BITHUMB", "BINANCE", "BTC")
P = {"entry": Decimal("0.300"), "mid": Decimal("0.500"), "exit": Decimal("0.800")}
EXPECTED, MIN_RATIO, WINDOW_DAYS = 43200, Decimal("0.8"), 30

def mysql(sql, batch=True):
    args = ["mysql", "-h127.0.0.1", "-uapplication", "-papplication", "premiumspread", "-N"] + (["--batch"] if batch else [])
    r = subprocess.run(args + ["-e", "SET time_zone='+00:00'; " + sql], capture_output=True, text=True)
    if r.returncode: sys.exit("mysql error: " + r.stderr)
    return [l.split("\t") for l in r.stdout.strip().splitlines() if l]

def pct(s, p):
    n = len(s); h = Decimal(n - 1) * p
    lo = int(h.to_integral_value(ROUND_FLOOR)); hi = min(lo + 1, n - 1)
    return (s[lo] + (s[hi] - s[lo]) * (h - lo)).quantize(Decimal("0.000001"), ROUND_HALF_UP)

def utc(dt): return dt.astimezone(timezone.utc).replace(tzinfo=None)

def compute(day):
    frm = utc(datetime(day.year, day.month, day.day, tzinfo=KST) - timedelta(days=WINDOW_DAYS))
    to = utc(datetime(day.year, day.month, day.day, tzinfo=KST))
    rows = mysql(f"SELECT minute_at, close FROM premium_minute WHERE korea_exchange='{PAIR[0]}' AND foreign_exchange='{PAIR[1]}' "
                 f"AND symbol='{PAIR[2]}' AND minute_at >= '{frm:%F %T}' AND minute_at < '{to:%F %T}'")
    last = (to - timedelta(minutes=1)).strftime("%F %T")
    if not any(r[0] == last for r in rows): return frm, to, "LastMinuteMissing", len(rows), None
    need = (Decimal(EXPECTED) * MIN_RATIO).to_integral_value(rounding="ROUND_CEILING")
    if Decimal(len(rows)) < need: return frm, to, "InsufficientEvidence", len(rows), None
    s = sorted(Decimal(r[1]) for r in rows)
    return frm, to, "Computed", len(rows), {k: pct(s, v) for k, v in P.items()} | {"high": s[-1], "low": s[0]}

mode = sys.argv[1]
if mode == "verify":
    d = date(2026, 12, 2)
    frm, to, kind, n, v = compute(d)
    st = mysql(f"SELECT window_from, window_to, entry_value, mid_value, exit_value, high, low, sample_count FROM premium_box_baseline "
               f"WHERE korea_exchange='{PAIR[0]}' AND foreign_exchange='{PAIR[1]}' AND symbol='{PAIR[2]}' AND box_date='{d}'")[0]
    mine = [f"{frm:%F %T}", f"{to:%F %T}", str(v["entry"]), str(v["mid"]), str(v["exit"]), str(v["high"]), str(v["low"]), str(n)]
    print("stored:", st); print("mine  :", mine); print("MATCH" if st == mine else "DIFF")
    sys.exit(0 if st == mine else 1)

existing = {r[0] for r in mysql("SELECT box_date FROM premium_box_baseline")}
now = datetime.now(timezone.utc).replace(tzinfo=None).strftime("%F %T.%f")
d, end, ins, skipped = date(2026, 10, 1), date(2026, 12, 1), [], []
while d <= end:
    frm, to, kind, n, v = compute(d)
    if kind != "Computed": skipped.append((str(d), kind, n))
    elif str(d) in existing: skipped.append((str(d), "exists", n))
    else:
        print(f"{d} n={n} P30={v['entry']} P50={v['mid']} P80={v['exit']} hi={v['high']} lo={v['low']}")
        ins.append(f"('{PAIR[0]}','{PAIR[1]}','{PAIR[2]}','{d}','{frm:%F %T}','{to:%F %T}',0.300,{v['entry']},0.500,{v['mid']},"
                   f"0.800,{v['exit']},{v['high']},{v['low']},{n},{EXPECTED},'{now}')")
    d += timedelta(days=1)
print("skipped:", skipped)
print(f"insert 대상 {len(ins)}행")
if mode == "apply" and ins:
    mysql("INSERT IGNORE INTO premium_box_baseline (korea_exchange, foreign_exchange, symbol, box_date, window_from, window_to, "
          "entry_percentile, entry_value, mid_percentile, mid_value, exit_percentile, exit_value, high, low, sample_count, "
          "expected_count, computed_at) VALUES " + ",".join(ins))
    print("rows now:", mysql("SELECT COUNT(*), MIN(box_date), MAX(box_date) FROM premium_box_baseline")[0])
