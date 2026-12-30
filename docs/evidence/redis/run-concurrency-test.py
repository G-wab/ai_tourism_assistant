#!/usr/bin/env python3
"""同一参数并发 11 个 /recommend 请求：期望 1 个成功、9 个锁占用 409、1 个触发限流 429。"""
import concurrent.futures, json, time, urllib.request, urllib.error, uuid

URL = "http://localhost:3200/api/travel/recommend"
BODY = json.dumps({"city": "成都", "days": 2, "budget": 1500}).encode("utf-8")
TOTAL = 11

def one(i):
    req = urllib.request.Request(URL, data=BODY, method="POST",
                                 headers={"Content-Type": "application/json; charset=utf-8"})
    start = time.time()
    try:
        with urllib.request.urlopen(req, timeout=310) as r:
            status = r.status
            text = r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        status = e.code
        text = e.read().decode("utf-8", "replace")
    except Exception as e:
        status = -1
        text = str(e)
    elapsed = round(time.time() - start, 3)
    try:
        payload = json.loads(text)
    except Exception:
        payload = {"raw": text[:200]}
    return {"request": i, "status": status, "elapsed": elapsed,
            "code": payload.get("code"), "message": payload.get("message"),
            "success": payload.get("success"),
            "city": (payload.get("data") or {}).get("city") if isinstance(payload.get("data"), dict) else None}

start_all = time.time()
with concurrent.futures.ThreadPoolExecutor(max_workers=TOTAL) as pool:
    results = sorted(pool.map(one, range(1, TOTAL + 1)), key=lambda x: x["request"])

summary = {}
for r in results:
    summary[str(r["status"])] = summary.get(str(r["status"]), 0) + 1
out = {"params": {"city": "成都", "days": 2, "budget": 1500}, "total": TOTAL,
       "wallSeconds": round(time.time() - start_all, 2), "statusSummary": summary, "results": results}
print(json.dumps(out, ensure_ascii=False, indent=1))
open("concurrency-requests.json", "w", encoding="utf-8").write(json.dumps(out, ensure_ascii=False, indent=1))
