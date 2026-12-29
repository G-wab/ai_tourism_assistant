#!/usr/bin/env bash
set -u
BASE="http://localhost:3200/api/travel"
DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$DIR"
post_json() { curl -s -m 320 -o "$2" -w "%{time_total}" -X POST "$BASE/$1" -H "Content-Type: application/json; charset=utf-8" --data-binary "$3"; }
echo "--- hello ---"
curl -s -m 10 -o final-hello.json -w "hello HTTP %{http_code} time=%{time_total}s\n" "$BASE/hello"
echo "--- plans before ---"
curl -s -m 10 -o final-plans-before.json -w "plans-before HTTP %{http_code}\n" "$BASE/plans"
echo "--- validation days=0 ---"
curl -s -m 10 -o final-validation.json -w "validation HTTP %{http_code}\n" -X POST "$BASE/recommend" -H "Content-Type: application/json; charset=utf-8" --data-binary '{"city":"杭州","days":0,"budget":800}'
echo "--- recommend first ---"
t1=$(post_json recommend final-recommend-1.json '{"city":"杭州","days":1,"budget":800}')
echo "recommend-1 HTTP 200 time=${t1}s"
echo "--- plans after first ---"
curl -s -m 10 -o final-plans-after-first.json -w "plans-after-first HTTP %{http_code}\n" "$BASE/plans"
echo "--- recommend second (cache) ---"
t2=$(post_json recommend final-recommend-2.json '{"city":"杭州","days":1,"budget":800}')
echo "recommend-2 HTTP 200 time=${t2}s"
echo "--- plans after second ---"
curl -s -m 10 -o final-plans-after-second.json -w "plans-after-second HTTP %{http_code}\n" "$BASE/plans"
echo "--- chat basic ---"
tb=$(curl -s -N -m 120 -o final-chat-basic-sse.txt -w "%{time_total}" -X POST "$BASE/chat" -H "Content-Type: application/json; charset=utf-8" --data-binary '{"sessionId":"final-basic","message":"你好，只回复收到"}')
echo "chat-basic time=${tb}s"
echo "--- chat single tool ---"
ts=$(curl -s -N -m 120 -o final-chat-single-tool-sse.txt -w "%{time_total}" -X POST "$BASE/chat" -H "Content-Type: application/json; charset=utf-8" --data-binary '{"sessionId":"final-tool","message":"北京有什么美食？请调用工具查询，然后用一句话回答"}')
echo "chat-single-tool time=${ts}s"
echo "--- chat followup with tool history ---"
tf=$(curl -s -N -m 120 -o final-chat-followup-sse.txt -w "%{time_total}" -X POST "$BASE/chat" -H "Content-Type: application/json; charset=utf-8" --data-binary '{"sessionId":"final-tool","message":"刚才查到的北京美食是什么？不要调用工具，一句话回答"}')
echo "chat-followup time=${tf}s"
echo "--- RAG SSE ---"
tr=$(curl -s -N -m 120 -o final-rag-answer-sse.txt -w "%{time_total}" -X POST "$BASE/chat" -H "Content-Type: application/json; charset=utf-8" --data-binary '{"sessionId":"final-rag","message":"帝都有哪些皇家建筑？请用一两句话介绍"}')
echo "rag-sse time=${tr}s"
echo "--- sessions ---"
curl -s -m 10 -o final-sessions.json -w "sessions HTTP %{http_code}\n" "$BASE/sessions"
python - <<'PY'
import json
m={}
for name,file in [('recommend_first','final-recommend-1.json'),('recommend_second','final-recommend-2.json'),('validation','final-validation.json'),('plans_before','final-plans-before.json'),('plans_after_first','final-plans-after-first.json'),('plans_after_second','final-plans-after-second.json'),('sessions','final-sessions.json')]:
    d=json.load(open(file,encoding='utf-8-sig'))
    m[name]={'code':d.get('code'),'success':d.get('success')}
    if name.startswith('recommend'):
        data=d.get('data') or {}; m[name].update(city=data.get('city'),days=data.get('days'),totalBudget=data.get('totalBudget'),itineraryDays=len(data.get('dailyItinerary') or []),error=data.get('error'))
    if name.startswith('plans'): m[name]['count']=len(d.get('data') or [])
    if name=='sessions': m[name]['count']=len(d.get('data') or [])
    if name=='validation': m[name]['message']=d.get('message')
print(json.dumps(m,ensure_ascii=False,indent=1))
PY
