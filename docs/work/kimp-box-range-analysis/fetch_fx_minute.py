"""Twelve Data USD/KRW 1분봉 수집 (2020-04-06~). 이어받기 가능, 일일 사용량 상한 보호.
앱 배치도 같은 키로 하루 약 288회를 쓰므로 daily_usage 가 CAP 을 넘으면 멈춘다(다음 날 다시 실행).
출력: $KIMP_DATA_DIR/fx_minute.npy  (n,2) [봉 종료 UTC epoch, 종가]
"""
import json, os, sys, time, urllib.request, urllib.parse
from datetime import datetime, timezone, timedelta
import numpy as np

OUT = os.environ.get("KIMP_DATA_DIR", os.path.dirname(os.path.abspath(__file__)) + "/data")
KEY = os.environ["EXCHANGE_RATE_API_KEY"]; CAP = int(os.environ.get("TD_DAILY_CAP", "450"))
PATH = f"{OUT}/fx_minute.npy"
START = datetime(2020, 4, 6, tzinfo=timezone.utc); NOW = datetime.now(timezone.utc).replace(second=0, microsecond=0)

def get(url):
    for i in range(6):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "research-client/1.0"}), timeout=30) as r:
                return json.loads(r.read())
        except Exception as e:  # noqa: BLE001
            print("retry", i, e, file=sys.stderr); time.sleep(5 * (i + 1))
    raise RuntimeError("fail")
def usage(): return get(f"https://api.twelvedata.com/api_usage?apikey={KEY}")

rows = {}
if os.path.exists(PATH):
    for t, p in np.load(PATH): rows[float(t)] = float(p)
def save():
    np.save(PATH, np.array(sorted(rows.items()), dtype=np.float64)); return len(rows)

s = datetime.fromtimestamp(max(rows), timezone.utc) if rows else START
calls = 0; data_calls = 0
while s < NOW:
    if calls % 20 == 0:
        u = usage(); calls += 1
        if u.get("daily_usage", 0) >= CAP:
            print("daily cap reached", u, "stop at", s.isoformat(), file=sys.stderr); break
    e = min(s + timedelta(minutes=4990), NOW)
    url = (f"https://api.twelvedata.com/time_series?symbol=USD/KRW&interval=1min&timezone=UTC&outputsize=5000"
           f"&start_date={urllib.parse.quote(s.strftime('%Y-%m-%d %H:%M:%S'))}&end_date={urllib.parse.quote(e.strftime('%Y-%m-%d %H:%M:%S'))}&apikey={KEY}")
    d = get(url); calls += 1; data_calls += 1
    for v in d.get("values", []):
        t = datetime.fromisoformat(v["datetime"]).replace(tzinfo=timezone.utc).timestamp() + 60
        p = float(v["close"])
        if 800 <= p <= 2500: rows[t] = p
    if d.get("status") == "error" and "No data" not in d.get("message", ""):
        print("error", d.get("message"), file=sys.stderr); time.sleep(60); continue
    s = e
    if data_calls % 20 == 0: print("fx 1m up to", s.isoformat(), "rows", save(), "calls", calls, file=sys.stderr)
    time.sleep(9)
print("fx 1m done/paused rows", save(), "calls", calls, "last", s.isoformat(), file=sys.stderr)
