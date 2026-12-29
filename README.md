# AI 旅游助手

基于大模型的旅游行程规划与多轮对话应用：Spring Boot 4 后端 + Vue 3 / Vant 移动端 H5，支持结构化行程生成、Spring AI 流式对话与框架托管工具循环、Caffeine 缓存、百炼 Embedding 混合检索与 Function Calling 工具调用。

> 当前状态（2026-12-29）：核心迁移已完成并合入 `main`。
> 已实现：Spring AI Structured Output 行程生成、Caffeine 缓存、`@Tool` 工具迁移、最新窗口与工具消息配对修复、线程池 + Spring AI 流式工具循环、百炼 `qwen3.7-text-embedding` 预热与关键词/向量 RRF 混合检索。
> 待办：前端流式展示修复、文档全面纠偏、全量回归与发布标签（后续收口）。
> 迁移方案见 [项目开发文档-AI旅游助手v3.md](./项目开发文档-AI旅游助手v3.md)。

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
```

| 模块 | 职责 | 关键文件 |
|---|---|---|
| 接口层 | 5 个 REST/SSE 接口、参数校验（`@Valid`）、统一返回 `Result<T>` | `controller/TravelController.java`、`common/` |
| 行程生成 | Spring AI Structured Output + Caffeine 缓存 + 落库 `trip_plan` | `service/TravelPlanner.java`、`service/TravelService.java`、`config/SpringAiConfig.java` |
| 异步与流式对话 | 线程池、SSE 流式输出、框架托管工具循环、工具事件推送与落库 | `config/AsyncConfig.java`、`service/ChatStreamService.java`、`service/ChatHistoryAssembler.java` |
| 混合检索 | 本地关键词 LIKE + 百炼向量余弦 + RRF 融合，启动预热 27 条知识库 | `service/RagService.java`、`service/DashScopeEmbeddingClient.java`、`service/EmbeddingWarmUp.java` |
| 工具 | `@Tool` 注解工具：景点检索 / 模拟天气 / 保存行程 | `tool/*.java` |
| 持久化 | H2 内存库（启动重建）+ MyBatis-Plus：会话、消息、行程 | `entity/*`、`mapper/*`、`resources/db/` |
| H5 前端 | 首页 / 行程详情 / 对话 / 我的 四个页面 | `travel-h5-java/src/views/*` |

旧版 `LLMutils`、`Tool`、`ToolRegistry` 已标记 `@Deprecated`，仅保留源码用于协议层对比，主链路不再使用。

---

## 2. 快速开始

**前置**：JDK 17+（本地验证 JDK 25）、Maven 3.9+、Node 18+、本地 Ollama `qwen3:8b` 或任意 OpenAI 兼容对话模型、阿里云百炼 Embedding API Key。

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
```

`application.yml` 通过 `spring.config.import: optional:file:./.env[.properties]` 读取该文件，`.env` 已被 `.gitignore` 忽略，**禁止提交**。环境变量与 `.env` 同名时优先使用环境变量；也可不建 `.env`，全部通过环境变量注入。

### 2.2 启动后端

```bash
cd travel-java-server
# 本地 Ollama 可选：关闭思考模式以加速
export SPRING_AI_OPENAI_CHAT_OPTIONS_REASONING_EFFORT=none
mvn clean package
java -jar target/travel-java-server-0.0.1-SNAPSHOT.jar
```

启动时 `EmbeddingWarmUp` 会为知识库中 `embedding` 为空的条目调用百炼批量生成向量；未配置密钥或调用失败时只记录日志并降级为关键词检索，不阻断启动。

| 环境变量 | 默认值 | 说明 |
|---|---|---|
| `LLM_API_KEY` | 无（必填） | 对话模型密钥；本地 Ollama 可填任意非空值 |
| `AI_BASE_URL` | `http://localhost:11434/v1` | Spring AI 2.0.1 基于 openai-java SDK，**需包含 `/v1`** |
| `AI_MODEL` | `qwen3:8b` | 行程生成与对话模型 |
| `AI_TIMEOUT` / `AI_MAX_RETRIES` | `300s` / `1` | 客户端与请求级超时/重试，含 OkHttp 读写超时定制 |
| `EMBEDDING_API_KEY` | 回退到 `LLM_API_KEY` | 阿里云百炼 Embedding 密钥 |
| `EMBEDDING_BASE_URL` | 上方百炼工作空间地址 | 百炼 MaaS 地址，末尾带 `/api/v1`；客户端拼接原生接口路径 |
| `EMBEDDING_MODEL` | `qwen3.7-text-embedding` | 百炼向量模型 |
| `EMBEDDING_ENABLED` | `true` | 关闭后跳过预热与向量路，仅用关键词检索 |
| `EMBEDDING_TIMEOUT_SECONDS` | `30` | 单次 Embedding 请求超时 |

其他配置：`spring.cache.caffeine.spec=maximumSize=500,expireAfterWrite=2h`、`rag.top-k=3`、`chat.max-history=8`、`llm.timeout-seconds=300`。

### 2.3 启动前端

```bash
cd travel-h5-java
npm install
npm run dev   # 默认 http://localhost:5173，请求地址硬编码为 http://localhost:3200
```

---

## 3. 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/travel/hello` | 健康检查 |
| POST | `/api/travel/recommend` | 同步生成结构化行程（Spring AI Structured Output + 缓存 + 落库） |
| POST | `/api/travel/chat` | SSE 流式对话（`text/event-stream`），事件格式 `chunk` / `done` / `error`，工具事件通过 `chunk` 文本输出 |
| GET | `/api/travel/plans` | 最近 20 条行程（没有按 planId 回看单条行程的接口，已知限制） |
| GET | `/api/travel/sessions` | 最近 20 个会话 |

参数校验失败返回 HTTP 200 + 业务码 `code=400`（沿用 v2 契约）。

---

## 4. 验证结果与踩坑记录

- 自动测试：`mvn clean package` **BUILD SUCCESS**，**24 个用例中 22 通过、2 个在线用例默认跳过**（需环境变量开启）。证据见 [docs/evidence/day1/README.md](./docs/evidence/day1/README.md) 与 [docs/evidence/day2/README.md](./docs/evidence/day2/README.md)。
- 百炼 Embedding：`qwen3.7-text-embedding` 真实调用成功，返回 **1024 维**向量；该 MaaS 地址只支持 DashScope 原生路径 `/services/embeddings/text-embedding/text-embedding`，调用 OpenAI 兼容的 `/embeddings` 返回 404，因此使用自建客户端适配。
- 混合检索：启动预热 **27/27** 条成功；10 组同义查询对比，关键词路命中 0/10，混合路命中 **10/10**。
- 流式对话（本地 Ollama，关闭思考模式）：
  - 第 1 轮普通回复：8.04s，SSE 分片正常、`done` 正常；
  - 第 2 轮工具调用：9.51s，输出工具事件并调用 `search_attractions`，落库顺序为 assistant(tool_calls) → tool → assistant；
  - 第 3 轮历史对话：3.46s，携带工具消息的历史经转换后被模型正常接受。
- **Spring AI 2.0.1 踩坑**：
  1. `base-url` 必须带 `/v1`，否则 404。
  2. 自动配置的请求级超时默认 60s 且属性未传入；通过 `defaultOptions(timeout/maxRetries)` 与 `OpenAiHttpClientBuilderCustomizer` 修复。
  3. 流式工具调用需用 `MethodToolCallbackProvider` 生成回调并装饰，以保留原有工具事件文案与落库能力。

---

## 5. 当前已知限制

- **持久化**：H2 内存库，重启数据清空；`/plans` 只提供列表，前端点击历史行程会重新调用生成。
- **前端**：`fetchStream` 存在预读丢弃首帧、无行缓冲问题；请求地址硬编码 localhost；切换会话不加载历史消息。
- **安全**：无鉴权、用户固定为 `guest`、CORS 允许任意来源且带凭证、H2 控制台开启；仅适合本地演示。
- **输出字段**：`TravelRecommendVO` 的 `error`/`rawResponse` 字段会被 Structured Output schema 一并要求模型输出，后续可收敛。
- **工具返回**：`AttractionKb.embedding` 已通过 `@JsonIgnore` 从工具 JSON 中排除，避免向量文本膨胀上下文。
- **测试**：真实 LLM 与 Embedding 调用不纳入默认自动测试，在线验证通过环境变量开启；端到端证据为脚本手工触发。

---

## 6. 后续待办

- 前端流式展示修复与接口地址配置化；
- 文档纠偏：修正迁移文档中种子数据数量、超时与 base-url 描述等与实测不一致处；
- 全量回归、最终证据整理与版本标签发布。
