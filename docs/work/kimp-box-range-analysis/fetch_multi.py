"""범용 캔들 수집기 (재시작 시 이어받기). 출력: $KIMP_DATA_DIR/{min|sec}/{venue}_{market}.npy  (n,2) [봉 종료 UTC epoch, 종가]

사용:
  python fetch_multi.py bithumb KRW-ETH 1m 2020-01-27
  python fetch_multi.py upbit   KRW-BTC 1s 2026-09-01
  python fetch_multi.py binfut  ETHUSDT 1m 2020-01-27
  python fetch_multi.py binspot BTCUSDT 1s 2026-09-01
"""
import json, os, sys, time, urllib.request, urllib.parse
from datetime import datetime, timezone, timedelta
import numpy as np

OUT = os.environ.get("KIMP_DATA_DIR", os.path.dirname(os.path.abspath(__file__)) + "/data")
venue, market, itv, start_s = sys.argv[1:5]
START = datetime.fromisoformat(start_s).replace(tzinfo=timezone.utc)
SEC = 1 if itv == "1s" else 60
SUB = f"{OUT}/{'sec' if itv == '1s' else 'min'}"; os.makedirs(SUB, exist_ok=True)
PATH = f"{SUB}/{venue}_{market}.npy"
NOW = datetime.now(timezone.utc).replace(microsecond=0)

def get(url, retries=10):
    for i in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "research-client/1.0"})
            with urllib.request.urlopen(req, timeout=30) as r:
                return json.loads(r.read())
        except urllib.error.HTTPError as e:
            wait = 5 * (i + 1) if e.code == 429 else 2 * (i + 1)
            print("http", e.code, "retry", i, file=sys.stderr); time.sleep(wait)
        except Exception as e:  # noqa: BLE001
            print("retry", i, e, file=sys.stderr); time.sleep(2 * (i + 1))
    raise RuntimeError(url)

rows = {}
if os.path.exists(PATH):
    for t, p in np.load(PATH): rows[float(t)] = float(p)
def save():
    a = np.array(sorted(rows.items()), dtype=np.float64); np.save(PATH, a); return len(a)

def korea(base, sleep):
    """최신 → 과거 200봉씩. 이미 받은 가장 오래된 시각부터 이어받고, 끝나면 최신 구간 보충."""
    path = "seconds" if itv == "1s" else "minutes/1"
    def page(to):
        if venue == "bithumb":
            q = urllib.parse.quote((to + timedelta(hours=9)).strftime("%Y-%m-%d %H:%M:%S"))
        else:
            q = urllib.parse.quote(to.strftime("%Y-%m-%dT%H:%M:%SZ"))
        d = get(f"{base}/v1/candles/{path}?market={market}&count=200&to={q}")
        return d if isinstance(d, list) else []
    def walk(to, stop_ts):
        n = 0
        while to.timestamp() > stop_ts:
            d = page(to)
            if not d: break
            oldest = None
            for c in d:
                s = datetime.fromisoformat(c["candle_date_time_utc"]).replace(tzinfo=timezone.utc)
                rows[s.timestamp() + SEC] = float(c["trade_price"])
                oldest = s if oldest is None or s < oldest else oldest
            if oldest >= to: break
            to = oldest; n += 1
            if n % 500 == 0: print(market, itv, "pages", n, to.isoformat(), "rows", save(), file=sys.stderr)
            time.sleep(sleep)
    if rows:
        walk(datetime.fromtimestamp(min(rows) - SEC, timezone.utc), START.timestamp())
        walk(NOW, max(rows))
    else:
        walk(NOW, START.timestamp())

def binance(base, path, limit, sleep):
    t = int((max(rows) if rows else START.timestamp()) * 1000)
    end = int(NOW.timestamp() * 1000); n = 0
    while t < end:
        d = get(f"{base}{path}?symbol={market}&interval={itv}&startTime={t}&limit={limit}")
        if not d: break
        for k in d: rows[k[0] / 1000 + SEC] = float(k[4])
        t = d[-1][0] + SEC * 1000; n += 1
        if n % 300 == 0: print(market, itv, "pages", n, datetime.fromtimestamp(t / 1000, timezone.utc).isoformat(), "rows", save(), file=sys.stderr)
        time.sleep(sleep)

if venue == "bithumb": korea("https://api.bithumb.com", 0.06)
elif venue == "upbit": korea("https://api.upbit.com", 0.11)
elif venue == "binfut": binance("https://fapi.binance.com", "/fapi/v1/klines", 1500, 0.15)
elif venue == "binspot": binance("https://api.binance.com", "/api/v3/klines", 1000, 0.08)
print(market, itv, "done", save(), file=sys.stderr)
