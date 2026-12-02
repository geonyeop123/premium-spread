"""premium_hour·premium_day 빈 칸 채우기 — PremiumCacheOperations.aggregateData 와 같은 규칙.
hour = 그 시간 분봉, day = 그 KST 날짜의 시간봉. high=max, low=min, open=첫 open, close=마지막 close, count=합, fx_rate=마지막.
avg = Σ(avg·count)/Σcount (scale 4 HALF_UP). 단 count=0(백필) 행이 섞이면 avg 단순 평균(같은 반올림) — count=0 표시는 합으로 이어진다.
이미 있는 행은 건드리지 않는다(INSERT IGNORE). usage: agg_backfill.py dry|apply
"""
import subprocess, sys
from collections import defaultdict
from datetime import datetime, timedelta, timezone
from decimal import Decimal, ROUND_HALF_UP

PAIR = ("BITHUMB", "BINANCE", "BTC")
KST = timedelta(hours=9)
Q4 = Decimal("0.0001")

def mysql(sql):
    r = subprocess.run(["mysql", "-h127.0.0.1", "-uapplication", "-papplication", "premiumspread", "-N", "--batch", "-e",
                        "SET time_zone='+00:00'; " + sql], capture_output=True, text=True)
    if r.returncode: sys.exit("mysql error: " + r.stderr)
    return [l.split("\t") for l in r.stdout.strip().splitlines() if l]

def dec(x): return None if x in ("NULL", "") else Decimal(x)

def agg(rows):  # rows: [(t, high, low, open, close, avg, count, fx)] 시각 오름차순
    total = sum(r[6] for r in rows)
    if total > 0 and all(r[6] > 0 for r in rows):
        avg = (sum(r[5] * r[6] for r in rows) / Decimal(total)).quantize(Q4, ROUND_HALF_UP)
    else:
        avg = (sum(r[5] for r in rows) / Decimal(len(rows))).quantize(Q4, ROUND_HALF_UP)
    return (max(r[1] for r in rows), min(r[2] for r in rows), rows[0][3], rows[-1][4], avg, total, rows[-1][7])

W = f"korea_exchange='{PAIR[0]}' AND foreign_exchange='{PAIR[1]}' AND symbol='{PAIR[2]}'"
now = datetime.now(timezone.utc).replace(tzinfo=None)
cur_hour = now.replace(minute=0, second=0, microsecond=0)

minutes = [(datetime.fromisoformat(r[0]), dec(r[1]), dec(r[2]), dec(r[3]), dec(r[4]), dec(r[5]), int(r[6]), dec(r[7]))
           for r in mysql(f"SELECT minute_at, high, low, open, close, avg, count, fx_rate FROM premium_minute WHERE {W} ORDER BY minute_at")]
have_h = {r[0] for r in mysql(f"SELECT hour_at FROM premium_hour WHERE {W}")}
by_h = defaultdict(list)
for m in minutes:
    h = m[0].replace(minute=0, second=0)
    if h < cur_hour: by_h[h].append(m)
new_h = {h: agg(v) for h, v in sorted(by_h.items()) if f"{h:%F %T}" not in have_h}

# 일봉: 기존 시간봉 + 새 시간봉으로 KST 날짜별
hours = {datetime.fromisoformat(r[0]): (datetime.fromisoformat(r[0]), dec(r[1]), dec(r[2]), dec(r[3]), dec(r[4]), dec(r[5]), int(r[6]), dec(r[7]))
         for r in mysql(f"SELECT hour_at, high, low, open, close, avg, count, fx_rate FROM premium_hour WHERE {W}")}
for h, v in new_h.items(): hours[h] = (h,) + v
have_d = {r[0] for r in mysql(f"SELECT day_at FROM premium_day WHERE {W}")}
today_kst = (now + KST).date()
by_d = defaultdict(list)
for h in sorted(hours):
    d = (h + KST).date()
    if d < today_kst: by_d[d].append(hours[h])
new_d = {d: agg(v) for d, v in sorted(by_d.items()) if str(d) not in have_d}

def fmt(v): return "NULL" if v is None else str(v)
print(f"시간봉 신규 {len(new_h)}행 ({min(new_h):%m-%d %H}Z ~ {max(new_h):%m-%d %H}Z)" if new_h else "시간봉 신규 0행")
print(f"  그중 count=0(전부 백필) {sum(1 for v in new_h.values() if v[5] == 0)}행")
print(f"일봉 신규 {len(new_d)}행: {', '.join(str(d) for d in new_d)}")
for d, v in list(new_d.items())[-3:]: print(" ", d, v)
if sys.argv[1] == "apply":
    ts = now.strftime("%F %T")
    for chunk in range(0, len(new_h), 500):
        part = list(new_h.items())[chunk:chunk + 500]
        mysql("INSERT IGNORE INTO premium_hour (korea_exchange, foreign_exchange, symbol, hour_at, high, low, open, close, avg, count, fx_rate, created_at) VALUES "
              + ",".join(f"('{PAIR[0]}','{PAIR[1]}','{PAIR[2]}','{h:%F %T}',{v[0]},{v[1]},{v[2]},{v[3]},{v[4]},{v[5]},{fmt(v[6])},'{ts}')" for h, v in part))
    if new_d:
        mysql("INSERT IGNORE INTO premium_day (korea_exchange, foreign_exchange, symbol, day_at, high, low, open, close, avg, count, fx_rate, created_at) VALUES "
              + ",".join(f"('{PAIR[0]}','{PAIR[1]}','{PAIR[2]}','{d}',{v[0]},{v[1]},{v[2]},{v[3]},{v[4]},{v[5]},{fmt(v[6])},'{ts}')" for d, v in new_d.items()))
    print("hour:", mysql(f"SELECT COUNT(*), MIN(hour_at), MAX(hour_at) FROM premium_hour WHERE {W}")[0])
    print("day :", mysql(f"SELECT COUNT(*), MIN(day_at), MAX(day_at) FROM premium_day WHERE {W}")[0])
    print("created_at 표시:", ts, "UTC")
