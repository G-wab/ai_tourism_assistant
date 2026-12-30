# MySQL 与 Redis 改造设计方案（方案 B：持久化 + 缓存击穿防护 + 限流）

> 状态：**P0（MySQL 持久化）、P1（Redis 并发防重与限流）与后续补充的 JWT 认证已实施并验收（2026-12-30）；P2 仍为可选设计待实施**。运行环境为 MySQL + Redis，测试继续使用 H2 并默认关闭 Redis 功能；Caffeine 本地缓存保留。
> 目标：将业务数据切换到 MySQL 8 实现真正持久化，并用 Redis 解决同参数并发重复触发行程生成（缓存击穿/模型重复调用）与对话/行程接口限流问题，形成可在简历与面试中讲清的工程化改造。

---

## 0. 实施进展

| 阶段 | 状态 | 说明 |
|---|---|---|
| P0 MySQL 持久化 | **已完成（2026-12-30）** | 已加入 `mysql-connector-j`；`application.yml` 运行环境切 MySQL 且 `spring.sql.init.mode: never`；`application-test.yml` 保留 H2；新增 `docker-compose.yml`（仅 MySQL 服务）与 `docker/mysql/init/01-schema.sql`、`02-data.sql`（无 DROP，显式 utf8mb4）；`.env.example` 增加 MySQL 配置。验收见 `docs/evidence/mysql/README.md`：27 条知识库预热、生成行程 94.6s、对话成功，重启后库内计数与 `/plans`、`/sessions` 均保留。 |
| P1 Redis 并发防重与限流 | **已完成（2026-12-30）** | 已引入 `spring-boot-starter-data-redis`；`RedisConfig` 定义解锁/限流 Lua 脚本；`RecommendLockService`（SET NX PX + token 校验释放）接入 `TravelService.recommend()`，未获锁请求等待 5s（验收时设 1s）后返回 HTTP 409；`RateLimitService` 固定窗口限流接入 `TravelController`（`/chat` 按 sessionId、`/recommend` 按 remoteAddr），超限返回 HTTP 429；Redis 故障 fail-open；前端 `request.js` 提取后端错误信息；`docker-compose.yml` 已加入 `redis:7` 服务；测试新增 `RedisFallbackTest`（默认通过）与 `RedisFeaturesLiveTest`（在线通过）。验收见 `docs/evidence/redis/README.md`。 |
| 附加：Spring Security + JWT 认证（原第 5 项问题） | **已完成（2026-12-30）** | 新增 `users` 表、注册/登录/me 接口、JWT 签发与校验、Security 过滤链、401/403 统一 JSON；行程/会话/工具保存均归属当前用户，`/chat` 限流按登录用户、`/recommend` 按用户+IP；前端新增登录/注册页与路由守卫。验收见 `docs/evidence/auth/README.md`。 |
| P2 可选增强 | 待实施 | 共享结果缓存、多实例、Testcontainers、Flyway、监控指标（本次不实施）。 |

> 实施偏差说明：`RedisConfig` 目前仅定义 Lua 脚本 Bean，未创建 JSON 序列化 `RedisTemplate`（P2 做共享结果缓存时再补）；`docker-compose.yml` 已包含 MySQL 8.0 与 Redis 7；本机 Docker 守护进程未运行，P0 使用 MySQL 9.6 隔离实例（3307）验证，P1 使用本机 Redis 3.2.100（DB5）+ 隔离 MySQL 验证。P1 忙碌返回业务码/HTTP 409（设计文案未指定具体码），限流返回 HTTP 429；`clientIp` 仅取 `remoteAddr`，不信任 `X-Forwarded-For`。`EmbeddingWarmUp` 仍会在每次启动时更新全部 27 条向量（未做“已有值跳过”的优化）。

---

## 1. 现状与问题

| 现状 | 位置 | 问题 |
|---|---|---|
| H2 内存库 `jdbc:h2:mem:travel` | `application.yml` | 重启数据全丢，行程/会话/消息仅是演示数据 |
| `spring.sql.init.mode: always` + `schema.sql` 含 `DROP TABLE IF EXISTS` | `application.yml`、`resources/db/schema.sql` | 若直接换 MySQL 会在每次启动清空全部数据 |
| `@Cacheable("trips")` + Caffeine | `TravelService.recommend()`、`application.yml` | 单机本地缓存；同一参数并发未命中时会同时触发多次长耗时模型调用（实测单次 100s 左右） |
| `/chat`、`/recommend` 无频率限制 | `TravelController` | 接口可被重复提交/刷调用，导致本地模型排队或云端 Token 成本失控 |
| 无用户鉴权，固定 `guest`（改造前） | 全局 | 限流键只能使用 `sessionId` / 客户端 IP；**已于 2026-12-30 通过 Spring Security + JWT 解决，见 `docs/evidence/auth/README.md`** |

当前已实现且应保持不变：Controller 接口契约、统一 `Result<T>`、SSE 事件格式 `chunk/done/error`、行程完整性校验、多轮工具配对、混合 RAG、默认测试使用 H2。

---

## 2. 目标架构

```
Vue H5 (:5173)
   │ REST + SSE
   ▼
TravelController
   ├─ RateLimitService ──────────────► Redis（Lua 计数，按接口/身份限流）
   ├─ TravelService
   │    ├─ 本地 Caffeine（L1，短 TTL，保持不变）
   │    ├─ RecommendLockService ─────► Redis（SET NX PX 单飞锁 + Lua 安全释放）
   │    └─ TravelPlanner / ChatClient ─► 对话模型
   └─ ChatStreamService（chatExecutor 线程池）
        └─ RagService → DashScopeEmbeddingClient
                 │
                 ▼
          MySQL 8（chat_session / chat_message / trip_plan / attraction_kb）
```

- **MySQL 是唯一事实来源**：会话、消息、行程、知识库与向量文本全部持久化。
- **Redis 只做协调类能力**：并发防重锁、接口限流；不替代数据库。Caffeine 继续作为单机读缓存；跨实例共享结果缓存列为后续可选阶段。
- **Redis 不可用时降级**：锁与限流 fail-open（记录 warn 日志，主流程仍可运行，代价是暂时失去防重/限流保护），避免缓存组件故障拖垮主流程。

---

## 3. MySQL 改造内容

### 3.1 配置与依赖

| 文件 | 具体调整 | 优先级 |
|---|---|---|
| `travel-java-server/pom.xml` | 新增 `com.mysql:mysql-connector-j`（runtime）；保留 H2 供测试；新增 `spring-boot-starter-data-redis`（与 3.2 共用） | P0 |
| `src/main/resources/application.yml` | 默认运行数据源改为 MySQL 8：`url: jdbc:mysql://${MYSQL_HOST:localhost}:${MYSQL_PORT:3306}/${MYSQL_DB:travel_assistant}?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false`，用户名/密码读取 `${MYSQL_USER}`/`${MYSQL_PASSWORD}`；`spring.sql.init.mode: never`（运行环境不自动建表/灌数）；删除 `h2.console` 或仅在 dev profile 开启 | P0 |
| `src/test/resources/application-test.yml` | 显式覆盖为 H2 内存库与 `spring.sql.init.mode: always`（继续使用 `db/schema.sql`、`db/data.sql`），确保所有单测不依赖本机 MySQL | P0 |
| 新增 `docker-compose.yml` | `mysql:8.0`（端口 3306、`MYSQL_DATABASE=travel_assistant`、字符集 `utf8mb4`、时区 `Asia/Shanghai`、`docker/mysql/init:/docker-entrypoint-initdb.d`、健康检查、持久化 volume）；`redis:7`（端口 6379、开启 AOF 可选、健康检查） | P0（MySQL 部分）/ P1（Redis 部分） |
| 新增 `docker/mysql/init/01-schema.sql` | 从现有 `schema.sql` 复制建表语句，**去掉 `DROP TABLE IF EXISTS`**，使用 `CREATE TABLE IF NOT EXISTS`；统一 utf8mb4、InnoDB；索引保持并把 `chat_message(session_id, created_at)` 作为重点 | P0 |
| 新增 `docker/mysql/init/02-data.sql` | 现有 27 条 `attraction_kb` 种子 + 默认欢迎会话；仅在空数据卷首次初始化时执行一次 | P0 |
| `src/main/resources/db/schema.sql`、`data.sql` | 继续作为 H2 测试初始化脚本保留；也可与 `docker/mysql/init` 共享同一份 SQL 生成逻辑，避免两份漂移 | P0 |
| `travel-java-server/.env.example` | 增加 `MYSQL_HOST/PORT/DB/USER/PASSWORD`、`REDIS_HOST/PORT/PASSWORD` 占位，不写入真实值 | P0 |

### 3.2 数据与代码适配

| 模块/文件 | 具体调整 | 说明 |
|---|---|---|
| `entity/*`、`mapper/*` | 字段类型基本兼容，无需改接口；确认 `AttractionKb.embedding` 使用 `TEXT`/`MEDIUMTEXT`（1024 维 JSON 文本约 10–12KB，TEXT 足够；若后续维度增大改 `MEDIUMTEXT`） | P0 |
| `service/EmbeddingWarmUp` | 启动时若 `attraction_kb` 已有 `embedding` 可跳过重复调用，仅补齐缺失行；失败只降级不阻断启动（保持现有行为） | P1 |
| `README.md` / 已知限制 | 删除“H2 内存库重启清空”限制，补充 MySQL 配置、Docker 启动步骤、持久化验证结果 | P0 |
| 测试 | 单测继续跑 H2；新增一个可选集成测试或脚本验证 MySQL 连接与建表（可用 Testcontainers 作为 P2 增强） | P1/P2 |

### 3.3 验收口径（MySQL）

1. `mvn clean package` 通过，测试仍使用 H2、不依赖本地 MySQL。
2. 启动 `docker compose up -d mysql` 后应用正常启动，27 条知识库与默认会话初始化完成，Embedding 预热 27/27。
3. 生成一条行程、发送两轮对话后**重启应用**，再次查询 `/plans` 与 `/sessions`，数据仍在且条数不减少。
4. 日志中确认 `spring.sql.init.mode` 不再执行 DROP/重复灌数；密钥均在 `.env`，未入库。

---

## 4. Redis 改造内容（方案 B）

### 4.1 基础设施与配置

| 文件 | 具体调整 | 优先级 |
|---|---|---|
| `pom.xml` | 新增 `spring-boot-starter-data-redis`（Lettuce 客户端，默认连接池可选） | P1 |
| 新增 `config/RedisConfig.java` | 定义 `StringRedisTemplate`（Lua 脚本与简单键值）与 `RedisTemplate<String,Object>`（JSON 序列化，如后续扩展共享结果缓存）；统一 key 前缀 `travel:` | P1 |
| `application.yml` | 已增加 `spring.data.redis.host/port/password/database/timeout`（均可环境变量覆盖）；业务配置 `recommend.lock.wait-ms: 5000`、`recommend.lock.ttl: 330s`、`rate-limit.chat.limit: 20`、`rate-limit.chat.window: 60s`、`rate-limit.recommend.limit: 10`、`rate-limit.recommend.window: 60s` | P1（已完成） |

### 4.2 功能一：行程生成并发防重（缓存击穿/重复生成）

**问题**：当前 `@Cacheable` 命中后很快，但同一参数并发首次请求会同时进入 `TravelPlanner.plan()`，重复调用模型并写多条 `trip_plan`。

**设计**：
- 新增 `service/RecommendLockService.java`（或 `RecommendGuard`）：基于 Redis `SET key value NX PX ttl` 获取锁；`value` 为本次请求 UUID；释放时用 Lua 比对 token 后删除，避免误删他人锁。
- 锁键：`travel:lock:recommend:{city}:{days}:{budget}`；TTL 取 `AI_TIMEOUT + 30s`（默认 330s），覆盖一次长行程生成；进程崩溃时锁自动过期。
- 修改 `TravelService.recommend()` 流程：
  1. 命中本地 Caffeine（`@Cacheable` 仍保留）→ 直接返回；
  2. 未命中 → 尝试获取 Redis 锁；
  3. **获锁者**：二次检查缓存 → 调用 `travelPlanner.plan()` → 校验（已有）→ `persistPlan` → 写入缓存 → `finally` 释放锁；
  4. **未获锁者**：短轮询等待结果（间隔 100ms，最多 `wait-ms`，单实例内等待 Caffeine 被写入即可）；超时仍未就绪则返回业务错误码（建议 `code=409`，文案“同参数行程正在生成，请稍后重试”），不触发第二次 LLM 调用；
  5. 获锁者失败：不写缓存，释放锁，后续请求可重试。
- 注意：`@Cacheable` 与锁需要在同一代理调用链上，避免自调用失效；推荐把“锁 + 生成 + 落库”放进独立的 `RecommendCoordinator` 方法或保持 `@Cacheable` 在外层、锁逻辑在内层。
- 失败降级：Redis 连不上时记录 warn 并直接走原流程（fail-open）。

**验收口径**：
- 准备一个可计数的桩或日志计数（如 `TravelPlanner` 调用计数 / 日志 `[recommend] plan start`），对同一参数并发发起 5 个请求：
  - 期望：仅 1 次 LLM 调用、`trip_plan` 仅新增 1 条；其余请求要么等待后拿到同一结果，要么返回“生成中”；
  - 没有 Redis 时：记录降级日志并仍可正常生成（允许重复调用）。
- 补充单元测试：锁获取成功/失败、token 校验释放、等待超时、失败不缓存。

### 4.3 功能二：接口限流

**设计**：
- 新增 `service/RateLimitService.java` + `common/RateLimitException.java`（或放在 `exception/`），使用 Redis Lua 实现固定窗口计数（原子 `INCR` + 首次 `EXPIRE`），返回是否允许及剩余时间。
- 限流维度：
  - `POST /chat`：key `travel:ratelimit:chat:{sessionId}`（无鉴权下以 sessionId 近似用户；如取 IP 可通过 `X-Forwarded-For`/remoteAddr，注意代理下可信性）；
  - `POST /recommend`：key `travel:ratelimit:recommend:{clientIp}`。
- 接入点：`TravelController`（进入 SSE/生成前调用）或在 `TravelService`/`ChatStreamService` 入口调用；超限抛 `RateLimitException`，在 `GlobalExceptionHandler` 统一返回 `Result` 业务码 `429` + 明确文案（如“请求过于频繁，请稍后再试”）。
- 对 SSE `/chat`：在创建/返回 `SseEmitter` 前完成限流检查，超限时返回 JSON 429 而非已建立的 SSE 流；前端 `fetchStream` 已检查 `response.ok`，会走错误回调并提示。
- 限流参数全部可配置；测试环境可关闭或设大阈值，避免单测触发。Redis 故障时 fail-open 并记录 warn。

**验收口径**：
- 配置阈值后连续请求超过限制，返回业务码 `429`，窗口结束后恢复；
- `/chat` 与 `/recommend` 分别计数、互不影响；
- 前端超限时显示错误提示，不出现页面卡死；
- 补充 Lua 逻辑或限流服务的单元测试（可用内存假实现或嵌入式 Redis/Testcontainers 作为 P2）。

### 4.4 可选后续阶段（不纳入本次必做）

| 阶段 | 内容 | 触发条件 |
|---|---|---|
| P2 | Redis 共享结果缓存（`travel:cache:recommend:*`，JSON 序列化、TTL 2h），支持多实例部署；Caffeine 降为短 TTL L1 | 需要多实例/负载均衡时再做 |
| P2 | Testcontainers 集成测试、Flyway 管理 MySQL 迁移 | 项目要继续演进或作为团队项目展示时 |
| P2 | Redis 指标（命中率、锁等待、限流次数）与 Actuator 暴露 | 需要监控与容量评估时 |

---

## 5. 改动文件清单与优先级

| 优先级 | 文件/模块 | 改动类型 | 依赖 | 预期影响 |
|---|---|---|---|---|
| P0 | `pom.xml`（MySQL 驱动 + Redis starter） | 修改 | 无 | 引入 MySQL/Redis 依赖；H2 测试继续可用 |
| P0 | `application.yml`、`application-test.yml` | 修改 | P0 依赖 | 运行环境 MySQL；测试 H2；不再启动清库 |
| P0 | `docker-compose.yml`、`docker/mysql/init/01-schema.sql`、`02-data.sql`、`.env.example` | 新增/修改 | P0 驱动 | 一条命令起 MySQL（+Redis）；数据卷可持久化 |
| P0 | `README.md`、`docs/回归记录.md`、`docs/evidence/final/README.md` | 修改 | MySQL 可用后 | 更新启动方式、持久化验证与新证据 |
| P1 | `config/RedisConfig.java`、`application.yml` Redis 配置 | 新增/修改 | Redis 容器 | 提供 RedisTemplate 与统一 key 前缀 |
| P1 | `service/RecommendLockService.java`、`TravelService.recommend()` | 新增/修改 | P0、P1 Redis 配置 | 同参数并发只触发 1 次模型调用；失败不缓存 |
| P1 | `service/RateLimitService.java`、`common/GlobalExceptionHandler.java`（现有异常处理）、`TravelController` | 新增/修改 | P1 Redis 配置 | `/chat`、`/recommend` 限流返回 429 |
| P1 | 测试：`RecommendLockTest`、缓存并发测试、限流测试；`TravelServiceCacheTest` 适配 | 新增/修改 | P1 服务 | 覆盖锁/等待/超时、失败不缓存、限流窗口 |
| P2 | Redis 共享结果缓存、Testcontainers、Flyway、Actuator 指标 | 新增 | P1 完成 | 支持多实例与更强工程化展示 |

---

## 6. 依赖关系与实施顺序

```
P0 依赖与环境（pom.xml、.env.example、docker-compose MySQL、init SQL）
        │
        ├─► P0 application.yml / application-test.yml 切 MySQL 与 H2 隔离
        │        │
        │        └─► P0 启动验证：预热 27/27、重启数据仍在 → 更新 README/证据
        │
P0 完成
        │
        ├─► P1 Redis 基础设施（starter、RedisConfig、编排文件加 redis 服务、配置）
        │        │
        │        ├─► P1 行程并发防重（锁服务 + TravelService 接入 + 并发测试）
        │        │        └─► 验证 5 并发只调用模型 1 次
        │        │
        │        └─► P1 限流（RateLimitService + 异常处理 + Controller 接入 + 限流测试）
        │                 └─► 验证超限 429 与窗口恢复
        │
        └─► P2 可选：共享结果缓存 / Testcontainers / Flyway / 监控指标
```

**硬性依赖**：
1. MySQL profile 与 `spring.sql.init.mode: never` 必须先完成，否则直接用 MySQL 启动会执行 `DROP TABLE` 清库。
2. 测试 profile 必须先切回 H2，否则自动测试依赖本地 MySQL，CI/他人环境不可复现。
3. Redis 锁依赖 Redis 配置与推荐生成缓存路径；限流依赖 Redis 配置与全局异常处理；两者可并行开发，但都应在 P0 完成后进行。
4. 并发防重验证需要真实或桩 LLM 计数；不能在未接入锁前声称“防缓存击穿”。

---

## 7. 预期影响与风险

### 正面影响
- **持久化**：重启不丢数据，历史行程、会话消息成为真实功能；`/plans` 不再因重启归零。
- **模型成本与稳定性**：同参数并发从 N 次模型调用降为 1 次，减少本地 Ollama 排队和云端 Token 浪费；与“单次约 100s”的生成耗时直接相关。
- **接口保护**：`/chat`、`/recommend` 限流，避免重复提交/刷接口拖垮服务。
- **简历与面试素材**：能讲清“为什么单机 Caffeine 不够、Redis 锁怎么防误删、为什么限流 fail-open、MySQL profile 隔离与启动脚本”，且可提供并发/持久化验证数据。

### 代价与风险
| 风险 | 影响 | 应对 |
|---|---|---|
| 启动脚本/`DROP TABLE` 误用 | 启动即清空 MySQL | 运行环境 `sql.init.mode: never`，初始化 SQL 只在 Docker 首次启动执行；代码评审检查 |
| 本地环境变重 | 需要 Docker/MySQL/Redis 才能跑完整应用 | 保留 H2 测试 profile；README 写清 Docker 一键启动与最小手工步骤 |
| 锁超时/误删 | 生成被中断或锁被他人释放 | TTL ≥ AI 超时 + 30s；UUID token + Lua 比较删除；finally 释放 |
| Redis 故障 | 防重/限流失效或主流程报错 | fail-open + warn 日志 + 告警（可选）；本地 Caffeine 仍可命中 |
| 限流键粒度粗 | 无鉴权下按 sessionId/IP 可能误伤或绕过 | 文档如实说明；sessionId 由前端生成时可被重置，仅作演示级限流；后续引入登录后改为 userId |
| Redis 与数据库一致性 | 缓存与 MySQL 不一致 | 当前 Caffeine 仅缓存生成结果且以只读结果为主；Redis 锁不存业务数据，不涉及双写一致性；若 P2 做共享结果缓存再设计失效策略 |
| 测试不稳定 | 并发/时间窗口测试偶发 | 锁逻辑用可控时钟/短 TTL；限流测试用固定窗口与小阈值；集成测试单独 profile |

---

## 8. 完成定义（本改造）

1. MySQL 运行 profile 启动正常，H2 测试 profile 不受影响，`mvn clean package` 与前端构建通过。
2. 重启应用后 `trip_plan`、`chat_session`、`chat_message`、`attraction_kb` 数据仍在；知识库预热 27/27。
3. 同参数并发 5 个 `/recommend` 请求仅触发 1 次模型调用、仅落库 1 条；证据含日志计数与响应。
4. `/chat`、`/recommend` 超过配置阈值返回 429；窗口结束后恢复；证据含连续请求输出。
5. 文档与简历口径更新：`README` 启动方式与已知限制、`docs/回归记录.md`、`docs/简历口径对照表.md`、新证据目录；未实现项不写。
