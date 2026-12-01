"""Twelve Data USD/KRW 1분봉 — 2026-08-31 ~ 2026-12-01 03:00 UTC 만 (로컬 분봉 채우기용).
출력: $KIMP_DATA_DIR/fx_minute_recent.npy (n,2) [봉 종료 UTC epoch, 종가]. 일일 사용량 CAP(기본 520) 넘으면 멈춤.
"""
import json, os, sys, time, urllib.request, urllib.parse
from datetime import datetime, timezone, timedelta
import numpy as np

OUT = os.environ["KIMP_DATA_DIR"]; KEY = os.environ["EXCHANGE_RATE_API_KEY"]; CAP = int(os.environ.get("TD_DAILY_CAP", "520"))
PATH = f"{OUT}/fx_minute_recent.npy"
S0, S1 = datetime(2026, 8, 31, tzinfo=timezone.utc), datetime(2026, 12, 1, 3, tzinfo=timezone.utc)

def get(url):
    for i in range(6):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "research-client/1.0"}), timeout=30) as r:
                return json.loads(r.read())
        except Exception as e:  # noqa: BLE001
            print("retry", i, e, file=sys.stderr); time.sleep(5 * (i + 1))
    raise RuntimeError("fail")

u = get(f"https://api.twelvedata.com/api_usage?apikey={KEY}")
print("usage before", {k: u.get(k) for k in ("daily_usage", "plan_daily_limit")}, file=sys.stderr)
rows, s, calls = {}, S0, 0
if os.path.exists(PATH):  # 이어받기: 받은 마지막 분 다음부터
    for t, p in np.load(PATH): rows[float(t)] = float(p)
    s = max(S0, datetime.fromtimestamp(max(rows), timezone.utc) - timedelta(minutes=1))
while s < S1:
    if u.get("daily_usage", 0) + calls >= CAP:
        print("cap reached, stop at", s.isoformat(), file=sys.stderr); break
    e = min(s + timedelta(minutes=4990), S1)
    url = (f"https://api.twelvedata.com/time_series?symbol=USD/KRW&interval=1min&timezone=UTC&outputsize=5000"
           f"&start_date={urllib.parse.quote(s.strftime('%Y-%m-%d %H:%M:%S'))}&end_date={urllib.parse.quote(e.strftime('%Y-%m-%d %H:%M:%S'))}&apikey={KEY}")
    d = get(url); calls += 1
    if d.get("status") == "error" and "No data" not in d.get("message", ""):
        print("error", d.get("message"), file=sys.stderr); time.sleep(60); continue
    for v in d.get("values", []):
        t = datetime.fromisoformat(v["datetime"]).replace(tzinfo=timezone.utc).timestamp() + 60
        p = float(v["close"])
        if 800 <= p <= 2500: rows[t] = p
    s = e
    time.sleep(9)
np.save(PATH, np.array(sorted(rows.items()), dtype=np.float64))
print("saved", len(rows), "rows, calls", calls, "last", s.isoformat(), file=sys.stderr)
