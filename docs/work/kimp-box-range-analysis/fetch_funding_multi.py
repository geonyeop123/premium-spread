"""Binance USDT-M 펀딩비 이력 (공개). 사용: python fetch_funding_multi.py ETHUSDT XRPUSDT SOLUSDT
출력: $KIMP_DATA_DIR/funding_{SYMBOL}.json  [[epoch, rate], ...]
"""
import json, os, sys, time, urllib.request
OUT = os.environ.get("KIMP_DATA_DIR", os.path.dirname(os.path.abspath(__file__)) + "/data")
for sym in sys.argv[1:]:
    rows, t = [], 1567296000000
    while True:
        with urllib.request.urlopen(urllib.request.Request(f"https://fapi.binance.com/fapi/v1/fundingRate?symbol={sym}&startTime={t}&limit=1000",
                                                           headers={"User-Agent": "research-client/1.0"}), timeout=30) as r:
            d = json.loads(r.read())
        if not d: break
        rows += [(int(x["fundingTime"]) // 1000, float(x["fundingRate"])) for x in d]
        if len(d) < 1000: break
        t = int(d[-1]["fundingTime"]) + 1; time.sleep(0.3)
    json.dump(rows, open(f"{OUT}/funding_{sym}.json", "w"))
    print(sym, len(rows), rows[0][0] if rows else None, file=sys.stderr)
