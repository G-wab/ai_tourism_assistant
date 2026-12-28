# AI 旅游助手（v3 迁移进行中）

基于大模型的旅游行程规划与多轮对话应用：Spring Boot 4 后端 + Vue 3 / Vant 移动端 H5，支持结构化行程生成（Spring AI Structured Output）、SSE 流式对话、Function Calling 工具调用与景点知识库检索。

> 当前状态（2026-12-28）：仓库基线为 v2，已完成 v3 **Day 1** 的 P0/P1：
> T1 同步行程迁移 Spring AI、T2 三工具 `@Tool` 迁移（旧链路兼容）、T5 Caffeine 缓存、多轮上下文修复、G1 依赖验证。
> **T3 流式迁移、T4 混合 RAG 尚未开始（Day 2）**；本 README 为 Day 1 骨架，Day 3 定稿并补齐全量证据。
> 详细迁移方案见 [项目开发文档-AI旅游助手v3.md](./项目开发文档-AI旅游助手v3.md)。

---

## 1. 架构与模块职责

```
travel-h5-java (Vue 3 + Vant, :5173)
        │  REST + SSE (:3200/api/travel)
        ▼
TravelController ──► TravelService（编排层）
                     ├─ TravelPlanner ──► Spring AI ChatClient ──► OpenAI 兼容 LLM
                     │                     · 结构化输出 .entity(TravelRecommendVO)
                     ├─ Caffeine 缓存（trips）
                     ├─ RagService（关键词检索 attraction_kb）
                     ├─ ChatHistoryAssembler（最新窗口 + tool 消息配对）
                     └─ legacy /chat（T3 前保留：LLMutils + ToolRegistry + Tool）
```

| 模块 | 职责 | 关键文件 |
|---|---|---|
| 接口层 | 5 个 REST/SSE 接口、参数校验（`@Valid`）、统一返回 `Result<T>` | `controller/TravelController.java`、`common/` |
| 行程生成 | Spring AI ChatClient 结构化输出 + Caffeine 缓存 + 落库 `trip_plan` | `service/TravelPlanner.java`、`service/TravelService.java`、`config/SpringAiConfig.java` |
| 对话与工具 | SSE 流式对话、多轮历史、Function Calling；3 个工具：景点检索 / 模拟天气 / 保存行程 | `service/TravelService.java`、`service/ChatHistoryAssembler.java`、`tool/*` |
| 知识库检索 | 城市 + 关键词 LIKE 检索（知识库仅 5 城 27 条） | `service/RagService.java`、`mapper/AttractionKbMapper.java` |
| 持久化 | H2 内存库（启动重建）+ MyBatis-Plus：会话、消息、行程 | `entity/*`、`mapper/*`、`resources/db/` |
| H5 前端 | 首页 / 行程详情 / 对话 / 我的 四个页面 | `travel-h5-java/src/views/*` |

> 工具类当前为双模式：既实现旧 `Tool` 接口（legacy `/chat` 使用），又提供 Spring AI `@Tool` 方法（新链路使用，由 `@org.springframework.ai.tool.annotation.Tool` 全限定标注以避开与旧接口同名冲突）。`Tool`、`ToolRegistry`、`LLMutils` 已标 `@Deprecated`，T3 完成后退役。

---

## 2. 快速开始

**前置**：JDK 17+（本地验证 JDK 25）、Maven 3.9+、Node 18+、一个 OpenAI 兼容 LLM 服务（默认本地 Ollama `qwen3:8b`）。

### 2.1 后端

```bash
cd travel-java-server
# 本地 Ollama 示例（Windows Git Bash 写法）
export LLM_API_KEY=ollama
export AI_BASE_URL=http://localhost:11434/v1   # 注意必须带 /v1（见第 4 节）
export AI_MODEL=qwen3:8b
# 本地 qwen3 可选：关闭思考模式以加速（Ollama OpenAI 兼容接口支持 reasoning_effort=none）
export SPRING_AI_OPENAI_CHAT_OPTIONS_REASONING_EFFORT=none
mvn clean package
java -jar target/travel-java-server-0.0.1-SNAPSHOT.jar
```

启动后接口地址：`http://localhost:3200/api/travel`。缺失 `LLM_API_KEY` 时启动即失败（fail-fast）。`mvn test` 使用 `test` profile 中的假 Key，不访问真实 LLM。

| 环境变量 | 默认值 | 说明 |
|---|---|---|
| `LLM_API_KEY` | 无（必填） | Spring AI 与 legacy 链路共用 |
| `AI_BASE_URL` | `http://localhost:11434/v1` | Spring AI 2.0.1 基于 openai-java SDK，**需包含 `/v1`**；硅基流动示例 `https://api.siliconflow.cn/v1` |
| `AI_MODEL` | `qwen3:8b` | 行程生成模型 |
| `AI_TIMEOUT` / `AI_MAX_RETRIES` | `300s` / `1` | 默认应用到 Spring AI 客户端与请求选项（含 OkHttp read timeout 定制） |
| `LLM_BASE_URL` / `LLM_MODEL` | `http://localhost:11434/v1` / `qwen3:8b` | 仅 legacy `/chat` 链路（T3 完成后移除） |
| `LLM_TIMEOUT_SECONDS` | `300` | legacy `/chat` 的 SSE 与读取超时 |
| `EMBEDDING_MODEL` | `BAAI/bge-large-zh-v1.5` | 已配置，T4 使用 |

`application.yml` 中 `chat.max-history=8`、`chat.max-tool-rounds=3`、`rag.top-k=3`、`spring.cache.caffeine.spec=maximumSize=500,expireAfterWrite=2h`。

### 2.2 前端

```bash
cd travel-h5-java
npm install
npm run dev   # 默认 http://localhost:5173，代理/请求地址硬编码为 http://localhost:3200
```

---

## 3. 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/travel/hello` | 健康检查 |
| POST | `/api/travel/recommend` | 同步生成结构化行程（Spring AI Structured Output + 缓存 + 落库） |
| POST | `/api/travel/chat` | SSE 流式对话（`text/event-stream`），当前仍为 legacy 链路，Day 2 迁移 |
| GET | `/api/travel/plans` | 最近 20 条行程（没有按 planId 回看单条行程的接口，已知限制） |
| GET | `/api/travel/sessions` | 最近 20 个会话 |

参数校验失败返回 HTTP 200 + 业务码 `code=400`（沿用 v2 契约），例如 `{"success":false,"code":400,"message":"天数不能小于1"}`。

---

## 4. Day 1 验证结果与踩坑记录

完整证据见 [docs/evidence/day1/README.md](./docs/evidence/day1/README.md)。

- `mvn clean package`：**BUILD SUCCESS，15 个测试全部通过**（上下文修复 5、缓存 2、Spring AI 装配/配置 2、工具注解发现 1、原有工具单测 4、contextLoads 1）。
- 真实接口（本地 Ollama `qwen3:8b`，关闭思考模式）：
  - `POST /recommend`：首次 **67.95s** 成功，结构化输出含 `dailyItinerary/budgetBreakdown/tips/warnings`，落库 1 条；
  - 同参数第二次：**35ms**（缓存命中），结果与首次一致，落库仍为 1 条；
  - `POST /recommend` 参数校验（days=0）：HTTP 200 + 业务码 400 `天数不能小于1`；
  - legacy `/chat` 三轮冒烟通过：简单回复 15.34s；带 `search_attractions` 工具第二轮 93.36s；第三轮 39.27s（证明修复后的历史含 assistant `tool_calls` + tool 消息可正常回传）。
- **Spring AI 2.0.1 踩坑（与 v3 文档原描述不同，已按实测修正）**：
  1. `base-url` **必须带 `/v1`**：2.0.1 改用 openai-java SDK，只拼 `/chat/completions`，按文档“不带 /v1”会 404。
  2. 请求级超时：自动配置的 `OpenAiChatOptions` 默认 `timeout=60s`，且 `spring.ai.openai.chat.options.timeout` 未被传入；同时 OkHttp 的 read timeout 未被 `timeout` 配置覆盖。需在 `SpringAiConfig` 中通过 `defaultOptions(OpenAiChatOptions.builder().timeout(...).maxRetries(...))` + `OpenAiHttpClientBuilderCustomizer` 同时设置，长行程 JSON 才能在 300s 内完成。
  3. 本地 qwen3:8b 默认开启思考模式极慢；本地联调可加 `SPRING_AI_OPENAI_CHAT_OPTIONS_REASONING_EFFORT=none`（仅 Ollama 联调建议，云端模型按供应商支持情况使用）。

---

## 5. 当前已知限制（截至 Day 1）

- **T3 未完成**：`/chat` 仍是裸线程 + 手写工具循环，流式 `tool_calls` 分片按 `index` 合并缺陷尚未修复；线程池/拆分 `ChatStreamService` 在 Day 2。
- **T4 未完成**：RAG 仍为关键词 LIKE；整条用户消息作为关键词，自然语言问句命中率低；知识库 27 条、覆盖 5 个城市。
- **持久化**：H2 内存库，重启数据清空；`/plans` 只提供列表，前端点击历史行程会重新调用生成。
- **前端**：`fetchStream` 存在预读丢弃首帧、无行缓冲问题（未在本日范围）；请求地址硬编码 localhost。
- **安全**：无鉴权、用户固定为 `guest`、CORS 允许任意来源且带凭证、H2 控制台开启；仅适合本地演示。
- **输出字段**：`TravelRecommendVO` 的 `error`/`rawResponse` 字段会被 Structured Output schema 一并要求模型输出（实测出现 `rawResponse` 存了模型说明文字），Day 2/3 可考虑收敛 schema。
- **测试**：真实 LLM 未纳入自动测试（自动测试均 Mock/Stub）；端到端证据为脚本手工触发，详见证据目录。

---

## 6. 路线图

- **Day 2**：T3 流式迁移（`ChatStreamService` + 线程池 + Spring AI 工具循环）、T4 混合 RAG（embedding 预热 + RRF）、前后端联调与增量证据。
- **Day 3**：全量 E2E 证据、回归、README 定稿、文档纠偏（27 条种子数据等）、合并 `main` 并打 `v3.0` tag。
