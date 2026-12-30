# Spring Security + JWT 登录与用户隔离验收（2026-12-30）

- 环境：隔离 MySQL 9.6（3307，含 `users` 表）+ 本机 Redis 3.2.100（DB5）+ 本地 Ollama `qwen3:8b`；JWT 密钥从本地 `.env` 读取，未写入仓库、日志或证据。
- 前端：Vite 预览 `http://127.0.0.1:5173`。
- 新增接口：`POST /api/travel/auth/register`、`POST /api/travel/auth/login`、`GET /api/travel/auth/me`；其余原有接口契约不变，但需要 `Authorization: Bearer <token>`。

## 1. 自动测试

`cd travel-java-server && mvn clean package`：

- **Tests run: 39, Failures: 0, Errors: 0, Skipped: 4**；`BUILD SUCCESS`。
- 新增测试：`JwtServiceTest`（签发/解析/篡改拒绝/密钥长度校验 3 项）、`AuthServiceTest`（BCrypt 注册、登录签发 JWT、重复用户名 409、错误密码 401 共 2 项）、`UserIsolationTest`（工具保存归属当前用户、行程列表按用户隔离、跨用户会话拒绝共 2 项）；`TravelServiceCacheTest` 增加“不同用户不共享缓存/各自落库”用例。
- 默认测试仍不依赖 MySQL/Redis（H2 + Redis 开关关闭）；4 个在线用例默认跳过（Embedding 1、RAG 评估 1、Redis 在线 2）。

## 2. 接口端到端验收（15/15 通过）

脚本：`run-auth-e2e.py`；结果：`auth-e2e-summary.json`、`auth-e2e-stdout.txt`。

| 用例 | 结果 |
|---|---|
| 未登录 `GET /plans` | HTTP 401，`code=401`，`message=未登录或登录已过期` |
| 未登录 `POST /chat` | HTTP 401，`code=401`（在建立 SSE 前被安全过滤链拦截） |
| 公开 `GET /hello` | HTTP 200 |
| 注册 alice | HTTP 200，返回用户（不含密码哈希） |
| 重复注册 alice | HTTP 409，`用户名已存在` |
| 错误密码登录 | HTTP 401，`用户名或密码错误` |
| 正确登录 | HTTP 200，返回 JWT（`tokenType=Bearer`、`expiresIn=86400`） |
| 带 Token `GET /auth/me` | HTTP 200，返回 alice 用户信息 |
| 伪造/非法 Token 访问 `/plans` | HTTP 401 |
| alice 真实 `POST /recommend` | HTTP 200，耗时 74.81s，返回杭州行程 |
| 行程隔离 | alice `/plans` 1 条，bob `/plans` 0 条；MySQL 中 `trip_plan.user_id=alice` |
| alice `POST /chat`（SSE） | HTTP 200，`done=true` |
| bob 使用 alice 的 sessionId 调用 `/chat` | HTTP 403，`无权访问该会话` |
| 会话列表隔离 | alice `/sessions` 包含自己的会话，bob 0 条；MySQL `chat_session.user_id=alice` |

> 验证过程中发现并修复：SSE 完成会触发 Servlet 异步派发，默认 `OncePerRequestFilter` 会跳过 async dispatch，导致 Spring Security 在回调时二次鉴权失败并打印 `AuthorizationDeniedException` 错误日志。已在 `JwtAuthenticationFilter` 覆盖 `shouldNotFilterAsyncDispatch()` 返回 `false`；修复后复验 SSE 正常、跨用户会话仍返回 403，服务日志 ERROR 数为 0。

## 3. 对话工具保存归属

向已登录的 alice 发送要求调用 `save_trip_plan` 的消息（`auth-tool-save-sse.txt`）：

- SSE `done=true`；服务日志 `[Tool:save_trip_plan] saved planId=tp-8bc06c52, city=杭州, days=1`；
- MySQL 中该 `trip_plan.user_id` 为当前登录用户 alice（非 `guest`），证明异步工具线程通过 `CurrentUser` ThreadLocal 正确继承用户。

## 4. 前端登录流程（无头浏览器）

`frontend-auth-ui.txt`：

| 步骤 | 结果 |
|---|---|
| 未登录打开 `/` | 路由守卫重定向到 `/login` |
| 切换到“注册”，填写用户名/昵称/密码并提交 | 注册后自动登录，写入 `token`（长度 210）并跳转首页，页面显示“规划你的旅程” |
| 进入 `/profile` | 显示当前用户昵称“前端测试”，存在“退出登录”入口 |
| 点击退出登录 | 清除 `token` 等本地存储，跳转 `/login`，登录页可见 |

## 5. 安全实现要点

- 密码使用 `BCryptPasswordEncoder` 存储，登录接口与用户信息响应都不返回密码哈希。
- `SecurityConfig` 关闭 CSRF/表单登录/HttpBasic，`SessionCreationPolicy.STATELESS`；`/api/travel/hello` 与注册/登录公开，其余接口要求认证；401/403 返回统一 `Result` JSON。
- JWT 使用 HS256，密钥要求至少 32 字节，来自环境变量 `JWT_SECRET`；`JWT_EXPIRATION` 默认 24h；无刷新 Token 与服务端登出黑名单（列入已知限制）。
- 行程缓存/防重锁 key、查询条件、`trip_plan.user_id`、`chat_session.user_id` 均已按登录用户名隔离；`/chat` 限流按用户，`/recommend` 按用户 + IP。
- 生产提醒：`.env` 中的 `JWT_SECRET` 由本机随机生成并已被 `.gitignore` 忽略；`.env.example` 仅为占位值；已有 MySQL 库升级需执行 `docker/mysql/migrations/20261230_add_users.sql`。
