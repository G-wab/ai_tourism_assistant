#!/usr/bin/env bash
set -u
BASE="http://localhost:3200/api/travel"
DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$DIR"
LOG="manual-verify-server.log"
: > multi-tool-20-summary.txt
ok=0
for i in $(seq 1 20); do
  f=$(printf "final-multi-tool-%02d.txt" "$i")
  before=$(wc -l < "$LOG")
  t=$(curl -s -N -m 150 -o "$f" -w "%{time_total}" -X POST "$BASE/chat" -H "Content-Type: application/json; charset=utf-8" --data-binary "{\"sessionId\":\"final-mt-$(printf '%02d' $i)\",\"message\":\"请同时调用 search_attractions 查询北京美食，并调用 get_weather 查询北京天气，然后用一句话总结。\"}")
  sleep 0.3
  delta=$(tail -n +$((before+1)) "$LOG" | grep -aE "\[Tool:(search_attractions|get_weather)\]")
  a=$(printf '%s\n' "$delta" | grep -ac "\[Tool:search_attractions\]")
  w=$(printf '%s\n' "$delta" | grep -ac "\[Tool:get_weather\]")
  d=$(grep -ac '"done":true' "$f")
  e=$(grep -ac '"error"' "$f")
  notice=$(grep -ac '工具执行\|search_attractions' "$f")
  if [ "$a" -ge 1 ] && [ "$w" -ge 1 ] && [ "$d" -ge 1 ] && [ "$e" -eq 0 ] && [ "$notice" -eq 0 ]; then ok=$((ok+1)); r=PASS; else r=FAIL; fi
  echo "run=$i time=${t}s searchTool=$a weatherTool=$w done=$d error=$e notice=$notice $r" | tee -a multi-tool-20-summary.txt
done
echo "PASS_COUNT=$ok/20" | tee -a multi-tool-20-summary.txt
