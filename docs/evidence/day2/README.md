# 混合检索与流式对话验证记录（2026-12-29）

环境：Windows / JDK 25 / Spring Boot 4.0.6 / Spring AI 2.0.1；对话模型为本地 Ollama `qwen3:8b`（关闭思考模式）；Embedding 为阿里云百炼 `qwen3.7-text-embedding`（密钥保存于本地忽略文件 `.env`，未入库、未写入证据）。

## 1. 百炼 Embedding 真实调用

- 结果：`EMBED_LIVE_OK model=qwen3.7-text-embedding dim=1024 elapsedMs=123`
- 原始摘要：`../embedding-live.txt`；命令：`EMBEDDING_LIVE_TEST=true mvn test -Dtest=EmbeddingLiveTest`
- 接口事实：该工作空间地址仅支持 DashScope 原生路径 `/services/embeddings/text-embedding/text-embedding`；OpenAI 兼容 `/embeddings` 返回 404，因此使用 `DashScopeEmbeddingClient` 适配。

## 2. 知识库预热与 10 组同义查询对比

- 启动预热：`[embedding] 预热完成，共 27 条，模型 qwen3.7-text-embedding`，日志见 `server-log-summary.txt`。
- 在线评估：`RAG_EVAL_LIVE=true mvn test -Dtest=RagEvalLiveTest`，结果见 `rag-eval.txt`。
  - 关键词路命中：**0/10**
  - 混合检索命中：**10/10**（RRF 融合后取 top-3）

## 3. 流式对话端到端

命令示例：`POST /api/travel/chat`，请求体 `{"sessionId":"sse-day2-final","message":"..."}`。

| 轮次 | 输入 | 耗时 | 结果 | 文件 |
|---|---|---|---|---|
| 1 | 你好，只回复收到 | 8.04s | SSE 输出 `收到` 与 `done` | `chat-turn1-sse.txt` |
| 2 | 北京有什么美食？请调用工具查询，然后用一句话回答 | 9.51s | 输出 `[工具调用中...]`、`[工具执行] search_attractions` 与流式回答；落库顺序 assistant(tool_calls) → tool → assistant | `chat-turn2-tool-sse.txt` |
| 3 | 用一句话总结刚才的推荐 | 3.46s | 携带工具消息历史经 Spring AI Message 转换后正常回复 | `chat-turn3-history-sse.txt` |

日志摘要 `server-log-summary.txt` 包含：启动预热进度、工具调用日志 `[Tool:search_attractions]`、`chat_message` 三类写入语句顺序。

## 4. 自动测试

`cd travel-java-server && mvn clean package`

结果：**Tests run: 24, Failures: 0, Errors: 0, Skipped: 2**（两个在线测试默认跳过，分别通过 `EMBEDDING_LIVE_TEST`、`RAG_EVAL_LIVE` 开启）。
