# Redis 行程并发防重与接口限流验收（P1，2026-12-30）

- 环境：本机 Redis **3.2.100**（127.0.0.1:6379，使用独立 DB5；密码从本机 Redis 配置读取，不写入仓库、日志或本文档）；MySQL 9.6 隔离实例（127.0.0.1:3307）；本地 Ollama `qwen3:8b`。
- 变更：`RecommendLockService`（SET NX PX + Lua token 校验释放）、`RateLimitService`（Lua 固定窗口计数）、`RedisConfig` 脚本 Bean、Controller 接入、GlobalExceptionHandler 429/409、前端错误信息提取。
- 验收时应用启动参数：`RECOMMEND_LOCK_WAIT_MS=1000`（缩短等待便于压测）、`RATE_LIMIT_CHAT_LIMIT=1`（便于验证对话限流）、`RATE_LIMIT_RECOMMEND_LIMIT=10`、`RATE_LIMIT_RECOMMEND_WINDOW=60s`；其余为默认配置。

## 1. Redis 在线测试

命令：`REDIS_LIVE_TEST=true REDIS_DATABASE=5 mvn -B test -Dtest=RedisFeaturesLiveTest`（密码通过环境变量传入）

结果：**Tests run: 2, Failures: 0, Errors: 0, Skipped: 0**；`BUILD SUCCESS`；原始输出见 `redis-live-test.log`。

| 用例 | 验证点 | 结果 |
|---|---|---|
| 锁互斥与释放 | 第一个请求 `ACQUIRED`；同 key 第二个请求 `BUSY`；错误 token 调用 release 后锁仍存在；正确 token 释放后可再次获取 | 通过 |
| 限流阈值与窗口 | limit=2、window=2s：前 2 次放行，第 3 次拒绝；等待 2.2s 后窗口过期再次放行 | 通过 |

## 2. 同参数并发 11 请求（真实接口 + MySQL + Redis）

脚本：`run-concurrency-test.py`；参数 `{"city":"成都","days":2,"budget":1500}`；11 个线程同时 `POST /api/travel/recommend`。

结果（`concurrency-requests.json`、`concurrency-stdout.txt`）：

| 指标 | 结果 |
|---|---|
| HTTP 状态分布 | **200 × 1**、**409 × 9**、**429 × 1** |
| 耗时 | 成功请求 146.99s；409 等待约 1.62–1.71s 后返回“同参数行程正在生成中，请稍后重试”；429 在 0.643s 返回“请求过于频繁，请稍后再试” |
| 模型调用 | 仅 1 次生成；服务日志 `[recommend] persisted planId` 计数 **1** |
| 数据库落库 | `trip_plan` 表 **1** 条（无重复落库） |
| 锁释放 | 压测后 Redis 中已无 `travel:lock:recommend:*` 锁键（成功请求结束后释放），说明 `finally` 释放与 token 校验生效 |
| 限流故障日志 | 服务日志无 ERROR/Exception；`[recommend] busy` 计数 9 |

> 说明：11 个请求中前 10 个进入锁判断（1 个获锁生成、9 个等待超时返回 409），第 11 个在进入锁前即被固定窗口限流拒绝为 429；因此最终结果严格为 1/9/1。

## 3. `/chat` 限流 HTTP 429 验证

配置 `RATE_LIMIT_CHAT_LIMIT=1`、`RATE_LIMIT_CHAT_WINDOW=60s`，同一 `sessionId=redis-limit-chat` 连续请求：

| 请求 | 结果 | 证据 |
|---|---|---|
| 第 1 次 | HTTP 200，SSE `done=true`，耗时 2.24s | `chat-limit-first-sse.txt` |
| 第 2 次 | **HTTP 429**，响应体 `{"code":429,"message":"请求过于频繁，请稍后再试","success":false,...}` | `chat-limit-second.json` |

## 4. 自动测试回归

`cd travel-java-server && mvn clean package`：

- **Tests run: 31, Failures: 0, Errors: 0, Skipped: 4**；`BUILD SUCCESS`。
- 默认通过 27 项；跳过的 4 项均为在线用例（`EmbeddingLiveTest` 1、`RagEvalLiveTest` 1、`RedisFeaturesLiveTest` 2）。
- `RedisFallbackTest` 2 项默认通过：验证关闭锁/限流开关时不访问 Redis、主流程不受影响。
- 测试 profile 关闭 Redis 功能且不依赖本机 Redis/MySQL。

## 5. 清理

测试后已删除 DB5 中 `travel:*` 测试键（`redis-keys-after-test.txt` 记录清理前仅剩对话限流键，锁键已释放）；临时 MySQL 实例与数据目录已停止并清理。

> 说明：本机 Redis 为 3.2.100，所用命令（`SET NX PX`、`INCR`、`PEXPIRE`、`EVAL`、`DEL`）与 `docker-compose.yml` 面向的 `redis:7` 兼容。Redis 密码通过环境变量注入，未写入任何仓库文件、证据文件或日志；`manual-verify-server.log` 为运行期临时日志，已被 `.gitignore` 忽略。
