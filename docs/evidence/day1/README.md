# Day 1 验证证据（2026-12-28）

环境：Windows / JDK 25.0.2 / Maven 3.9.15 / Spring Boot 4.0.6 / Spring AI 2.0.1；
LLM：本地 Ollama `qwen3:8b`（OpenAI 兼容接口 `http://localhost:11434/v1`，`LLM_API_KEY=ollama`，`SPRING_AI_OPENAI_CHAT_OPTIONS_REASONING_EFFORT=none`）。

## 1. 自动测试与构建

命令：`cd travel-java-server && mvn clean package`

结果：**BUILD SUCCESS，Tests run: 15, Failures: 0, Errors: 0, Skipped: 0**

| 测试类 | 用例数 | 验证点 |
|---|---|---|
| `ChatHistoryAssemblerTest` | 5 | 历史超过窗口取最新 8 条、assistant `tool_calls` 与 tool 响应配对、孤立 tool 丢弃、不完整工具调用剥离、旧简化格式归一化 |
| `TravelServiceCacheTest` | 2 | 同参数二次调用命中缓存（Planner 只调 1 次、不重复落库、<100ms）、失败结果不入缓存 |
| `SpringAiWiringTest` | 2 | ChatClient/ChatModel/EmbeddingModel Bean 装配成功；timeout=300s、maxRetries=1 配置绑定 |
| `ToolAnnotationTest` | 1 | Spring AI `MethodToolCallbackProvider` 可发现 3 个 `@Tool`：search_attractions / get_weather / save_trip_plan |
| `ToolIntegrationTest` | 4 | 原有 3 个工具逻辑回归通过 |
| `TravelJavaServerApplicationTests` | 1 | 应用上下文加载 |

> 注：JDK 25 下 Mockito 自附加不稳定，缓存测试改用内存 Stub 替身（`StubPlanner`），不依赖 Mockito。

## 2. 真实接口验证（服务进程：`server.log`）

启动参数：`LLM_API_KEY=ollama SPRING_AI_OPENAI_CHAT_OPTIONS_REASONING_EFFORT=none java -jar target/travel-java-server-0.0.1-SNAPSHOT.jar`

| 场景 | 请求/命令要点 | 结果 | 原始文件 |
|---|---|---|---|
| 健康检查 | `GET /api/travel/hello` | HTTP 200，`hello world` | `hello.json` |
| 行程生成 | `POST /recommend` `{"city":"杭州","days":1,"budget":800}` | HTTP 200，**67.95s**，`success=true`，返回 `dailyItinerary`（西湖/苏堤白堤/湖滨步行街）、`budgetBreakdown` 五项、`tips`/`warnings`，落库 1 条 | `recommend-1.json` |
| 行程列表（首次后） | `GET /api/travel/plans` | 1 条 | `plans-after-first.json` |
| 缓存命中 | 同参数再次 `POST /recommend` | HTTP 200，**35.18ms**，结果与首次完全一致，`persisted planId` 日志仍只有 1 条，`/plans` 仍 1 条 | `recommend-2.json`、`plans-after-second.json` |
| 参数校验 | `POST /recommend` `days=0` | HTTP 200 + 业务码 `code=400`，`message=天数不能小于1` | `validation.json` |
| 对话冒烟·第 1 轮 | `POST /chat` session `day1-smoke`：`你好，只回复收到` | HTTP 200，SSE 输出 `收到。`，**15.34s** | `chat-smoke.txt` |
| 对话冒烟·第 2 轮（工具） | 同 session：`北京有哪些美食？请调用工具查一下` | HTTP 200，**93.36s**，调用 `search_attractions`（命中全聚德烤鸭/炸酱面），输出 `[工具执行]` 与最终回答 | `chat-tool-smoke.txt` |
| 对话冒烟·第 3 轮 | 同 session：`谢谢，用一句话总结` | HTTP 200，**39.27s**，正常带回含 tool 消息的历史无协议报错 | `chat-third-turn.txt` |

日志 `server.log` 中可核对：
- `[recommend] persisted planId=...` 仅 1 次；
- 第 2 轮出现 `INSERT INTO chat_message (... tool_calls ...)`（中间轮 assistant 工具调用落库）与带 `tool_name/tool_call_id` 的 tool 消息落库，随后才是最终 assistant 消息；
- 每轮均执行 `SELECT ... ORDER BY created_at DESC,id DESC LIMIT 50` 读取最新窗口。

## 3. 失败尝试记录（G1 踩坑证据，保留用于说明为什么改配置/定制器）

| 尝试 | 配置/现象 | 结果 | 文件 |
|---|---|---|---|
| 首次 | 按 v3 文档 `base-url` 不带 `/v1` | 约 1.6s 返回 404（日志未单独留存，已由后续修正） | — |
| 仅设 `spring.ai.openai.timeout: 300s` | `Request failed`，耗时约 122s（60s 超时 × 2 次尝试） | 失败 | `server-attempt-timeout60s.log`、`recommend-attempt-timeout.json` |
| 增加 `spring.ai.openai.chat.timeout: 300s` | 仍约 122s 超时 | 失败 | `server-attempt-timeout-requestlevel.log`、`recommend-attempt-timeout-requestlevel.json` |
| 增加 `chat.options.timeout` | 仍约 122s（OkHttp read timeout 未对齐） | 失败 | `server-attempt-readtimeout60s.log`、`recommend-attempt-readtimeout60s.json` |
| 增加 `OpenAiHttpClientBuilderCustomizer` | 仍约 122s（请求级 `OpenAiChatOptions` 默认 60s 未被属性覆盖） | 失败 | `server-attempt-requestoptions60s.log`、`recommend-attempt-requestoptions60s.json` |
| 最终修复 | `SpringAiConfig` 同时设置 ChatClient `defaultOptions(timeout/maxRetries)` 与 OkHttp 全链路超时定制器 | 成功（见第 2 节） | `server.log`、`recommend-1.json` |

## 4. 复现方式

```bash
cd travel-java-server
mvn clean package
LLM_API_KEY=ollama \
SPRING_AI_OPENAI_CHAT_OPTIONS_REASONING_EFFORT=none \
java -jar target/travel-java-server-0.0.1-SNAPSHOT.jar

# 另开终端
curl -s -X POST http://localhost:3200/api/travel/recommend \
  -H "Content-Type: application/json" \
  -d '{"city":"杭州","days":1,"budget":800}'
curl -s -X POST http://localhost:3200/api/travel/recommend \
  -H "Content-Type: application/json" \
  -d '{"city":"杭州","days":1,"budget":800}'   # 第二次应 35ms 左右命中缓存
```

> 说明：真实耗时依赖本机 CPU 与模型推理速度，结果文件中的数值为本次实测；LLM 输出内容具有随机性，重跑时文本会不同，但结构、缓存与落库判据可重复验证。
