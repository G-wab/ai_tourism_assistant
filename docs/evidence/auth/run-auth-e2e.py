#!/usr/bin/env python3
"""认证与用户隔离端到端验收：未登录 401、注册/登录/me、JWT、行程/会话归属与跨用户 403。"""
import http.client, json, time, urllib.request, urllib.error, uuid

BASE = "http://localhost:3200/api/travel"
suffix = uuid.uuid4().hex[:6]
alice = f"alice_{suffix}"
bob = f"bob_{suffix}"
PASSWORD = "secret123"
results = []

def call(method, path, body=None, token=None, raw=False, timeout=320):
    headers = {"Content-Type": "application/json; charset=utf-8"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method, headers=headers)
    start = time.time()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            status = r.status
            try:
                text = r.read().decode("utf-8", "replace")
            except http.client.IncompleteRead as e:
                text = e.partial.decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        status = e.code
        text = e.read().decode("utf-8", "replace")
    elapsed = round(time.time() - start, 3)
    if raw:
        return status, text, elapsed
    try:
        payload = json.loads(text)
    except Exception:
        payload = {"raw": text[:300]}
    return status, payload, elapsed

def check(name, ok, detail):
    results.append({"case": name, "pass": bool(ok), "detail": detail})
    print(("PASS" if ok else "FAIL"), name, "|", detail)

# 1. 未认证拦截
s, b, _ = call("GET", "/plans")
check("unauthenticated /plans -> 401", s == 401 and b.get("code") == 401, f"HTTP {s} code={b.get('code')} msg={b.get('message')}")
s, b, _ = call("POST", "/chat", {"sessionId": "x", "message": "hi"})
check("unauthenticated /chat -> 401", s == 401 and b.get("code") == 401, f"HTTP {s} code={b.get('code')} msg={b.get('message')}")
s, b, _ = call("GET", "/hello")
check("/hello public -> 200", s == 200 and b.get("success") is True, f"HTTP {s}")

# 2. 注册 / 登录
s, b, _ = call("POST", "/auth/register", {"username": alice, "password": PASSWORD, "nickname": "小艾"})
check("register alice -> 200", s == 200 and b.get("data", {}).get("username") == alice, f"HTTP {s} user={b.get('data', {}).get('username')}")
s, b, _ = call("POST", "/auth/register", {"username": alice, "password": PASSWORD})
check("duplicate register -> 409", s == 409 and b.get("code") == 409, f"HTTP {s} msg={b.get('message')}")
s, b, _ = call("POST", "/auth/login", {"username": alice, "password": "wrong-pass"})
check("wrong password -> 401", s == 401 and b.get("code") == 401, f"HTTP {s} msg={b.get('message')}")
s, b, _ = call("POST", "/auth/login", {"username": alice, "password": PASSWORD})
alice_token = (b.get("data") or {}).get("token")
check("login alice -> JWT", s == 200 and bool(alice_token) and b.get("data", {}).get("tokenType") == "Bearer", f"HTTP {s} token_len={len(alice_token or '')} expiresIn={b.get('data', {}).get('expiresIn')}")
s, b, _ = call("GET", "/auth/me", token=alice_token)
check("GET /auth/me with token", s == 200 and b.get("data", {}).get("username") == alice, f"HTTP {s} username={b.get('data', {}).get('username')}")
s, b, _ = call("GET", "/plans", token="invalid.jwt.token")
check("invalid token -> 401", s == 401, f"HTTP {s} msg={b.get('message')}")

# 注册 bob
call("POST", "/auth/register", {"username": bob, "password": PASSWORD})
s, b, _ = call("POST", "/auth/login", {"username": bob, "password": PASSWORD})
bob_token = (b.get("data") or {}).get("token")
check("login bob -> JWT", s == 200 and bool(bob_token), f"HTTP {s}")

# 3. 行程归属（真实调用模型）
s, b, elapsed = call("POST", "/recommend", {"city": "杭州", "days": 1, "budget": 800}, token=alice_token)
plan_ok = s == 200 and b.get("success") is True and (b.get("data") or {}).get("city") == "杭州"
check("alice /recommend -> 200", plan_ok, f"HTTP {s} time={elapsed}s city={(b.get('data') or {}).get('city')}")
s, b, _ = call("GET", "/plans", token=alice_token)
alice_plans = len(b.get("data") or [])
s2, b2, _ = call("GET", "/plans", token=bob_token)
bob_plans = len(b2.get("data") or [])
check("plans isolated by user", alice_plans == 1 and bob_plans == 0, f"alice_plans={alice_plans} bob_plans={bob_plans}")

# 4. 对话归属与会话权限
session_id = "auth-chat-" + suffix
s, text, elapsed = call("POST", "/chat", {"sessionId": session_id, "message": "你好，只回复收到"}, token=alice_token, raw=True)
check("alice /chat SSE -> done", s == 200 and '"done":true' in text, f"HTTP {s} time={elapsed}s done={'\"done\":true' in text}")
s, b, _ = call("POST", "/chat", {"sessionId": session_id, "message": "读取别人的会话"}, token=bob_token)
check("bob using alice session -> 403", s == 403 and b.get("code") == 403, f"HTTP {s} msg={b.get('message')}")
s, b, _ = call("GET", "/sessions", token=alice_token)
alice_sessions = [x.get("sessionId") for x in (b.get("data") or [])]
s2, b2, _ = call("GET", "/sessions", token=bob_token)
bob_sessions = len(b2.get("data") or [])
check("sessions isolated by user", session_id in alice_sessions and bob_sessions == 0, f"alice_sessions={alice_sessions} bob_sessions={bob_sessions}")

summary = {"alice": alice, "bob": bob, "sessionId": session_id, "passed": sum(1 for r in results if r["pass"]), "total": len(results), "results": results}
open("auth-e2e-summary.json", "w", encoding="utf-8").write(json.dumps(summary, ensure_ascii=False, indent=1))
print(f"SUMMARY {summary['passed']}/{summary['total']}")
