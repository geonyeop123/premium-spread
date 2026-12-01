#!/bin/bash
set -euo pipefail
M="mysql -h127.0.0.1 -uapplication -papplication premiumspread --batch"
BK=/home/yeop/.local/share/premium-spread/kimp-box-range-analysis/backup
mkdir -p "$BK"
echo "== count=0 기존 행 (0 이어야 함)"; $M -e "SELECT COUNT(*) FROM premium_minute WHERE count=0" 2>/dev/null
mysqldump -h127.0.0.1 -uapplication -papplication --no-tablespaces --single-transaction premiumspread premium_minute 2>/dev/null > "$BK/premium_minute_before_backfill_20261201.sql"
echo "== backup"; ls -la "$BK"
echo "== insert"; $M < /home/yeop/.claude/jobs/958ad869/tmp/backfill.sql 2>/dev/null
echo "== after"; $M -e "SELECT COUNT(*) total, SUM(count=0) backfilled, SUM(count>0) live, MIN(minute_at), MAX(minute_at) FROM premium_minute WHERE symbol='BTC' AND korea_exchange='BITHUMB' AND foreign_exchange='BINANCE'" 2>/dev/null
echo "== remaining gaps (>1분)"
$M -e "
WITH t AS (SELECT minute_at, LAG(minute_at) OVER (ORDER BY minute_at) prev FROM premium_minute WHERE symbol='BTC' AND korea_exchange='BITHUMB' AND foreign_exchange='BINANCE')
SELECT COUNT(*) gaps, SUM(TIMESTAMPDIFF(MINUTE, prev, minute_at) - 1) missing_total, MAX(TIMESTAMPDIFF(MINUTE, prev, minute_at) - 1) longest
FROM t WHERE prev IS NOT NULL AND TIMESTAMPDIFF(MINUTE, prev, minute_at) > 1" 2>/dev/null
echo "== 최근 30일 표본 (박스 근거 80% 기준)"
$M -e "SELECT COUNT(*) n, ROUND(COUNT(*)/43200*100,1) pct FROM premium_minute WHERE symbol='BTC' AND korea_exchange='BITHUMB' AND foreign_exchange='BINANCE' AND minute_at >= '2026-10-31 15:00:00' AND minute_at < '2026-11-30 15:00:00'" 2>/dev/null
