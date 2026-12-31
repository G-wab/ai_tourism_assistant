# AI 旅游助手

![CI](https://github.com/G-wab/ai_tourism_assistant/actions/workflows/ci.yml/badge.svg)

基于大模型的旅游行程规划与多轮对话应用：Spring Boot 4 后端 + Vue 3 / Vant 移动端 H5，支持结构化行程生成、Spring AI 流式对话与框架托管工具循环、Caffeine 缓存、百炼 Embedding 混合检索与 Function Calling 工具调用。

> 当前状态（2026-12-30）：核心功能、前端修复、最终验收与历史回看闭环已完成并合入 `main`。  
> 已实现：Spring AI Structured Output 行程生成、Caffeine 缓存、`@Tool` 注解工具、最新窗口与工具消息配对修复、线程池 + Spring AI 流式工具循环、百炼 `qwen3.7-text-embedding` 预热与关键词/向量 RRF 混合检索、Redis 行程并发防重锁与接口限流、Spring Security + JWT 登录认证与用户数据隔离、历史会话消息与历史行程只读回看（按用户隔离，他人行程统一 404）、前端流式读取修复与配置化接口地址；行程输出增加完整性校验，城市选择改为可滚动网格列表，对话页不再展示工具卡片与工具过程，切换会话/刷新页面加载历史消息。  
> 仓库已配置 GitHub Actions CI（`.github/workflows/ci.yml`）：push / PR 自动执行后端 `mvn -B test`（H2，不依赖 MySQL/Redis/模型密钥）与前端 `npm ci && npm run build`。  
> 验收：最终自动验收与回归见 [docs/回归记录.md](./docs/回归记录.md)、[docs/evidence/final/README.md](./docs/evidence/final/README.md)；简历口径见 [docs/简历口径对照表.md](./docs/简历口径对照表.md)；MySQL 持久化（P0）、Redis 并发防重/限流（P1）、Spring Security + JWT 认证与历史回看闭环均已实施，证据见 [docs/evidence/mysql/README.md](./docs/evidence/mysql/README.md)、[docs/evidence/redis/README.md](./docs/evidence/redis/README.md)、[docs/evidence/auth/README.md](./docs/evidence/auth/README.md)、[docs/evidence/history/README.md](./docs/evidence/history/README.md)；P2 可选项方案见 [docs/MySQL与Redis改造方案.md](./docs/MySQL与Redis改造方案.md)（待实施）。  
> 项目开发文档见 [项目开发文档-AI旅游助手v3.md](./项目开发文档-AI旅游助手v3.md)。

---

## 1. 架构与模块职责

```
travel-h5-java (Vue 3 + Vant, :5173)
        │  REST + SSE (:3200/api/travel)
        ▼
TravelController
   ├─ TravelService ──► TravelPlanner ──► Spring AI ChatClient ──► 对话模型（OpenAI 兼容）
   │                      └─ Structured Output .entity(TravelRecommendVO)
   │                      └─ Caffeine 缓存 trips（失败不入缓存）
   └─ ChatStreamService（@Async chatExecutor 线程池）
          ├─ ChatHistoryAssembler（最新窗口 + tool 配对，再转 Spring AI Message）
          ├─ RagService（关键词 + 百炼向量召回，RRF 融合）
          │     └─ DashScopeEmbeddingClient（百炼原生 Embedding 接口）
          ├─ 3 个 @Tool 工具（景点检索 / 模拟天气 / 保存行程）
          └─ ChatClient.stream().chatResponse()（框架托管工具循环与分片合并）
                · 下游回调与工具执行统一调度回 chatExecutor 线程池（chat- 线程前缀）
```

| 模块      | 职责                                                                                                   | 关键文件                                                                                                                               |
| ------- | ---------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------- |
| 接口层     | 7 个 REST/SSE 接口（含历史会话消息、历史行程只读回看）、参数校验（`@Valid`）、统一返回 `Result<T>`                                    | `controller/TravelController.java`、`common/`                                                                                       |
| 行程生成    | Spring AI Structured Output + Caffeine 缓存 + 落库 `trip_plan` + 按 planId 只读回看                           | `service/TravelPlanner.java`、`service/TravelService.java`、`config/SpringAiConfig.java`                                             |
| 异步与流式对话 | 线程池、SSE 流式输出、框架托管工具循环、工具调用记录落库                                                                       | `config/AsyncConfig.java`、`service/ChatStreamService.java`、`service/ChatHistoryAssembler.java`                                     |
| 并发防重与限流 | Redis SET NX PX 同参数防重锁 + Lua token 释放；Lua 固定窗口限流（chat 按登录用户、recommend 按登录用户 + IP）；Redis 故障 fail-open | `config/RedisConfig.java`、`service/RecommendLockService.java`、`service/RateLimitService.java`、`common/GlobalExceptionHandler.java` |
| 认证与权限   | Spring Security 过滤链、BCrypt 密码、JWT 签发/校验、401/403 统一 JSON、用户数据归属隔离                                     | `security/*`、`controller/AuthController.java`、`service/AuthService.java`、`common/GlobalExceptionHandler.java`                      |
| 混合检索    | 本地关键词 LIKE + 百炼向量余弦 + RRF 融合，启动预热 27 条知识库                                                            | `service/RagService.java`、`service/DashScopeEmbeddingClient.java`、`service/EmbeddingWarmUp.java`                                   |
| 工具      | `@Tool` 注解工具：景点检索 / 模拟天气 / 保存行程                                                                      | `tool/*.java`                                                                                                                      |
| 持久化     | MySQL 8（`docker/mysql/init` 首次初始化）+ MyBatis-Plus：会话、消息、行程；默认测试用 H2                                   | `entity/*`、`mapper/*`、`docker/mysql/init/`、`resources/db/`（测试）                                                                     |
| H5 前端   | 首页 / 行程详情 / 对话 / 我的 四个页面                                                                             | `travel-h5-java/src/views/*`                                                                                                       |

### 1.1 一次完整 `/chat` 请求的数据流

1. **认证与限流**：请求需携带 `Authorization: Bearer <token>`；`JwtAuthenticationFilter` 校验 JWT 后把 `AuthUser` 写入 `SecurityContext`，未登录由 EntryPoint 返回 401 JSON；`/chat` 入口先按登录用户名做 Redis 限流，超限返回 HTTP 429。
2. **接口入口**：前端 `fetchStream()` 向 `POST /api/travel/chat` 发送 `{sessionId, message}`；`TravelController.chat()` 创建 `SseEmitter`（超时 300s）后交给 `TravelService.chat()`，后者委托 `ChatStreamService.streamChat()` 并立即返回 emitter。
3. **线程切换**：`ChatStreamService.streamChat()` 标注 `@Async("chatExecutor")`，在 `chat-` 前缀线程池中执行，避免为每次请求创建裸线程。
4. **会话与用户消息**：`ensureSession()` 查询或创建 `chat_session`；`saveMessage()` 把本轮 `user` 消息写入 `chat_message`。
5. **历史加载与修复**：`loadHistoryMessages()` 按 `created_at DESC, id DESC` 取最近窗口并反转为时间正序；`ChatHistoryAssembler.assemble()` 只保留最新有效窗口，把 assistant `tool_calls` 与其后的 tool 响应成对重建，过滤孤立或不完整的工具消息；`toSpringAiMessages()` 再转换为 `UserMessage` / `AssistantMessage`（含 `toolCalls`）/ `ToolResponseMessage`。
6. **RAG 注入**：`RagService.buildContext(message)` 用关键词 LIKE + `DashScopeEmbeddingClient` 向量余弦双路召回，RRF 融合取前 3 条，拼入 system prompt。
7. **模型与工具循环**：`ChatClient.prompt().messages(messages).toolCallbacks(wrapped).stream().chatResponse()` 交给 Spring AI 托管流式输出和工具循环；`RecordingToolCallback` 装饰 `MethodToolCallbackProvider` 生成的 3 个工具回调，在 `chatExecutor` 上执行工具并把调用/结果记录到内存列表（不向前端推送过程文案）。
8. **SSE 输出**：模型最终回答的增量通过 `publishOn(Schedulers.fromExecutor(chatExecutor))` 回到 `chat-` 线程，由 `sendChunk()` 以 `StreamChunkVO` JSON 发送；结束发送 `StreamDoneVO`；异常发送 `StreamErrorVO` 并 `completeWithError`。
9. **落库与收尾**：完成回调先 `persistToolRecords()`，按 assistant(`tool_calls`) → tool 记录的顺序写入 `chat_message`，再保存最终 assistant 回答，最后发送 `done` 并关闭 emitter。客户端断开时 `sendChunk()` 忽略发送异常，不打断模型流与最终落库。

---

## 2. 快速开始

**前置**：JDK 17+（本地验证 JDK 25）、Maven 3.9+、Node 18+、MySQL 8+ 与 Redis 6+（或 Docker Compose）、本地 Ollama `qwen3:8b` 或任意 OpenAI 兼容对话模型、阿里云百炼 Embedding API Key。

### 2.1 配置密钥

后端启动目录为 `travel-java-server`。复制配置样例并填入真实值：

```bash
cd travel-java-server
cp .env.example .env
# 编辑 .env：
# LLM_API_KEY=ollama                      本地 Ollama 占位值；云端对话模型填真实密钥
# AI_BASE_URL=http://localhost:11434/v1   需带 /v1；百炼兼容对话可填对应地址
# AI_MODEL=qwen3:8b
# EMBEDDING_API_KEY=<你的百炼 API Key>
# EMBEDDING_BASE_URL=https://llm-fpp8erolernmf7lu.cn-beijing.maas.aliyuncs.com/api/v1
# EMBEDDING_MODEL=qwen3.7-text-embedding
# MYSQL_HOST=localhost / MYSQL_PORT=3306 / MYSQL_DB=travel_assistant
# MYSQL_USER=travel / MYSQL_PASSWORD=travel_pass
# MYSQL_ROOT_PASSWORD=root_pass（仅 docker compose 初始化使用）
# REDIS_HOST=localhost / REDIS_PORT=6379 / REDIS_DATABASE=0 / REDIS_PASSWORD=redis_pass
# JWT_SECRET=<至少32字节随机字符串，可用 openssl rand -base64 32 生成>；JWT_EXPIRATION=86400s
```

`application.yml` 通过 `spring.config.import: optional:file:./.env[.properties]` 读取该文件，`.env` 已被 `.gitignore` 忽略，**禁止提交**。环境变量与 `.env` 同名时优先使用环境变量；也可不建 `.env`，全部通过环境变量注入。

### 2.2 准备 MySQL 与 Redis

```bash
# 仓库根目录执行；首次启动会创建数据卷并执行 docker/mysql/init 下的脚本
docker compose up -d mysql redis
docker compose ps   # 等待 mysql、redis 健康
```

如需连接已有 MySQL/Redis，在 `travel-java-server/.env` 中设置 `MYSQL_HOST/PORT/DB/USER/PASSWORD` 与 `REDIS_HOST/PORT/PASSWORD/DATABASE`；MySQL 需先手动执行 `docker/mysql/init/01-schema.sql`、`02-data.sql` 完成首次初始化；已有旧库升级请执行 `docker/mysql/migrations/20261230_add_users.sql` 新增 `users` 表（不清空业务数据）。**运行环境 `spring.sql.init.mode=never`**，不会在每次启动时清空或重复导入数据；`01-schema.sql` 不含 `DROP TABLE`。本地演示如不需要 Redis 防重/限流，可设 `RECOMMEND_LOCK_ENABLED=false`、`RATE_LIMIT_ENABLED=false` 临时关闭（自动测试默认关闭）。


### 2.3 启动后端

```bash
cd travel-java-server
# 本地 Ollama 可选：关闭思考模式以加速
export SPRING_AI_OPENAI_CHAT_OPTIONS_REASONING_EFFORT=none
mvn clean package
java -jar target/travel-java-server-0.0.1-SNAPSHOT.jar
```

启动时 `EmbeddingWarmUp` 会为知识库中 `embedding` 为空的条目调用百炼批量生成向量；未配置密钥或调用失败时只记录日志并降级为关键词检索，不阻断启动。

| 环境变量                                                                       | 默认值                                       | 说明                                                 |
| -------------------------------------------------------------------------- | ----------------------------------------- | -------------------------------------------------- |
| `LLM_API_KEY`                                                              | 无（必填）                                     | 对话模型密钥；本地 Ollama 可填任意非空值                           |
| `AI_BASE_URL`                                                              | `http://localhost:11434/v1`               | Spring AI 2.0.1 基于 openai-java SDK，**需包含 `/v1`**   |
| `AI_MODEL`                                                                 | `qwen3:8b`                                | 行程生成与对话模型                                          |
| `AI_TIMEOUT` / `AI_MAX_RETRIES`                                            | `300s` / `1`                              | 客户端与请求级超时/重试，含 OkHttp 读写超时定制                       |
| `EMBEDDING_API_KEY`                                                        | 回退到 `LLM_API_KEY`                         | 阿里云百炼 Embedding 密钥                                 |
| `EMBEDDING_BASE_URL`                                                       | 上方百炼工作空间地址                                | 百炼 MaaS 地址，末尾带 `/api/v1`；客户端拼接原生接口路径               |
| `EMBEDDING_MODEL`                                                          | `qwen3.7-text-embedding`                  | 百炼向量模型                                             |
| `EMBEDDING_ENABLED`                                                        | `true`                                    | 关闭后跳过预热与向量路，仅用关键词检索                                |
| `EMBEDDING_TIMEOUT_SECONDS`                                                | `30`                                      | 单次 Embedding 请求超时                                  |
| `MYSQL_HOST` / `MYSQL_PORT` / `MYSQL_DB`                                   | `localhost` / `3306` / `travel_assistant` | 运行环境 MySQL 连接（默认值匹配 `docker-compose.yml`）          |
| `MYSQL_USER` / `MYSQL_PASSWORD`                                            | `travel` / `travel_pass`                  | 应用数据库账号；生产/已有 MySQL 请改为自己的账号                       |
| `MYSQL_ROOT_PASSWORD`                                                      | `root_pass`                               | 仅 `docker compose` 初始化 MySQL 容器时使用                 |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_DATABASE`                             | `localhost` / `6379` / `0`                | Redis 连接（默认值匹配 `docker-compose.yml`）               |
| `REDIS_PASSWORD`                                                           | 空                                         | Redis 密码；Compose 默认 `redis_pass`，已有 Redis 请改为自己的密码 |
| `RECOMMEND_LOCK_ENABLED` / `RECOMMEND_LOCK_TTL` / `RECOMMEND_LOCK_WAIT_MS` | `true` / `330s` / `5000`                  | 行程防重锁开关、TTL、未获锁等待时间                                |
| `RATE_LIMIT_ENABLED` / `RATE_LIMIT_CHAT_LIMIT` / `RATE_LIMIT_CHAT_WINDOW`  | `true` / `20` / `60s`                     | 限流开关与 `/chat` 每登录用户固定窗口阈值                          |
| `RATE_LIMIT_RECOMMEND_LIMIT` / `RATE_LIMIT_RECOMMEND_WINDOW`               | `10` / `60s`                              | `/recommend` 每登录用户 + IP 固定窗口阈值                      |

其他配置：`spring.cache.caffeine.spec=maximumSize=500,expireAfterWrite=2h`、`rag.top-k=3`、`chat.max-history=8`、`chat.timeout-seconds=300`。

### 2.4 启动前端

```bash
cd travel-h5-java
npm install
npm run dev   # 默认 http://localhost:5173；接口地址可用 VITE_API_BASE_URL 覆盖，默认 http://localhost:3200/api/travel
```

前端环境变量样例见 `travel-h5-java/.env.example`；未设置时使用本地默认地址。

---

## 3. 接口

| 方法   | 路径                                          | 说明                                                                                                   |
| ---- | ------------------------------------------- | ---------------------------------------------------------------------------------------------------- |
| GET  | `/api/travel/hello`                         | 健康检查                                                                                                 |
| POST | `/api/travel/recommend`                     | 同步生成结构化行程（Spring AI Structured Output + 缓存 + 落库）                                                     |
| POST | `/api/travel/chat`                          | SSE 流式对话（`text/event-stream`），事件格式 `chunk` / `done` / `error`，`chunk` 仅输出模型最终回答文本                    |
| GET  | `/api/travel/plans`                         | 当前用户最近 20 条行程列表                                                                                      |
| GET  | `/api/travel/plans/{planId}`                | 单条历史行程只读回看：解析落库的 `plan_json`，返回与 `/recommend` 相同结构；不存在或属于他人统一返回 HTTP 404（避免遍历 planId 探测）             |
| GET  | `/api/travel/sessions`                      | 当前用户最近 20 个会话                                                                                        |
| GET  | `/api/travel/sessions/{sessionId}/messages` | 会话历史消息只读回看：只返回 `user` / `assistant` 最终文本，过滤 `tool` 记录与工具调用占位消息；他人会话返回 HTTP 403，未落库的新 sessionId 返回空列表 |
| POST | `/api/travel/auth/register`                 | 注册（用户名 3-30 位字母数字下划线，密码 6-64 位，BCrypt 存储）                                                            |
| POST | `/api/travel/auth/login`                    | 登录，返回 JWT（HS256）与用户信息                                                                                |
| GET  | `/api/travel/auth/me`                       | 当前登录用户信息                                                                                             |

参数校验失败返回 HTTP 200 + 业务码 `code=400`。除公开接口（`/hello`、`/auth/register`、`/auth/login`）外需请求头 `Authorization: Bearer <token>`；未登录返回 HTTP 401 JSON，越权访问他人会话返回 HTTP 403，他人行程统一返回 HTTP 404，历史会话/行程均按登录用户隔离。

---

## 4. 验证结果与踩坑记录

- 自动测试：`mvn clean package` **BUILD SUCCESS**，**43 个用例中 39 通过、4 个在线用例默认跳过**（需环境变量开启）。CI 配置见 `.github/workflows/ci.yml`（push / PR 自动执行后端 `mvn -B test` 与前端 `npm ci && npm run build`）。最终验收见 [docs/回归记录.md](./docs/回归记录.md) 与 [docs/evidence/final/README.md](./docs/evidence/final/README.md)；阶段证据见 [docs/evidence/day1/README.md](./docs/evidence/day1/README.md)、[docs/evidence/day2/README.md](./docs/evidence/day2/README.md)。
- 百炼 Embedding：`qwen3.7-text-embedding` 真实调用成功，返回 **1024 维**向量；该 MaaS 地址只支持 DashScope 原生路径 `/services/embeddings/text-embedding/text-embedding`，调用 OpenAI 兼容的 `/embeddings` 返回 404，因此使用自建客户端适配。
- 混合检索：启动预热 **27/27** 条成功；**30 组**同义查询（覆盖北京/上海/成都/杭州/西安全部 27 条知识库）对比，关键词路命中 **0/30**，混合路命中 **30/30**。证据见 [docs/evidence/rag-eval-30.txt](./docs/evidence/rag-eval-30.txt)。
- 流式对话（本地 Ollama，关闭思考模式）：
  - 第 1 轮普通回复：8.04s，SSE 分片正常、`done` 正常；
  - 第 2 轮工具调用：9.51s，调用 `search_attractions` 并仅流式输出最终回答，落库顺序为 assistant(tool_calls) → tool → assistant；
  - 第 3 轮历史对话：3.46s，携带工具消息的历史经转换后被模型正常接受。
  - 线程归属：流式开始、工具执行与流式完成日志线程均为 `chat-` 前缀；同轮多工具在最终代码上连续 20 次全部同时执行 `search_attractions` 与 `get_weather`，无解析失败、无工具过程泄漏。
- **MySQL 持久化（2026-12-30）**：运行环境已切换 MySQL，初始化脚本 4 表、27 条知识库与默认会话导入成功；真实生成行程 + 对话后重启后端，`trip_plan=1`、`chat_session=2`、`chat_message=2`、向量 27/27 均保持不变，`/plans` 与 `/sessions` 可查到重启前数据。证据见 [docs/evidence/mysql/README.md](./docs/evidence/mysql/README.md)。
- **Redis 防重与限流（2026-12-30）**：11 个同参数 `/recommend` 并发请求结果为 **1 个 200、9 个 409、1 个 429**，模型只调用 1 次、`trip_plan` 仅新增 1 条；`/chat` 超过阈值返回 HTTP 429；真实 Redis 在线测试 2/2 通过。证据见 [docs/evidence/redis/README.md](./docs/evidence/redis/README.md)。
- **JWT 登录与用户隔离（2026-12-30）**：`Spring Security + JWT` 接入完成；未登录 `/plans`、`/chat` 均返回 401，注册/登录/`me`、Token 校验、行程与会话按用户隔离、跨用户会话访问 403 共 **15/15** 接口用例通过；真实对话调用 `save_trip_plan` 时行程归属当前用户；前端注册/登录/个人页/退出登录无头浏览器验证通过。证据见 [docs/evidence/auth/README.md](./docs/evidence/auth/README.md)。
- **历史回看闭环（2026-12-30）**：新增 `GET /api/travel/sessions/{sessionId}/messages` 与 `GET /api/travel/plans/{planId}`；会话消息只返回 `user`/`assistant` 最终文本（过滤 `tool` 与工具调用占位消息），行程详情解析 `plan_json` 不再重复调用模型。`HistoryApiTest`（MockMvc 2 项）与 `UserIsolationTest` 新增 2 项覆盖 401/403/404/200 与过滤规则；真实 MySQL + 运行中 jar 联调 8 个场景全部符合预期（未登录 401、他人会话 403、本人 200 且只返回 2 条文本、他人行程 404、本人行程 200），测试数据已清理。证据见 [docs/evidence/history/README.md](./docs/evidence/history/README.md)、[docs/evidence/history/live-api.txt](./docs/evidence/history/live-api.txt)。
  - 带工具历史的下一轮：4.58s，直接根据上文回答美食与天气，未重复调用工具。
  - 检索问答 SSE：`帝都有哪些皇家建筑` 回答命中故宫博物院与天坛公园。
- 前端联调：`npm run build` 成功；无头浏览器验证首页、详情缺参提示、带参详情生成、对话普通流式通过；对话页仅展示最终回答，不展示工具卡片与工具过程文案；`request.js` 已修复首帧预读丢失与跨分块行解析问题。
- **Spring AI 2.0.1 踩坑**：
  1. `base-url` 必须带 `/v1`，否则 404。
  2. 自动配置的请求级超时默认 60s 且属性未传入；通过 `defaultOptions(timeout/maxRetries)` 与 `OpenAiHttpClientBuilderCustomizer` 修复。
  3. 流式工具调用需用 `MethodToolCallbackProvider` 生成回调并装饰，以记录工具调用与结果用于历史落库，工具过程不推送给前端。
