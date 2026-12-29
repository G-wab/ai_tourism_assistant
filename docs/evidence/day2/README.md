# 混合检索、流式对话与联调验证记录（2026-12-29）

环境：Windows / JDK 25 / Spring Boot 4.0.6 / Spring AI 2.0.1；对话模型为本地 Ollama `qwen3:8b`（关闭思考模式）；Embedding 为阿里云百炼 `qwen3.7-text-embedding`（密钥保存在本地忽略文件 `.env`，未入库、未写入证据）。

## 1. 百炼 Embedding 真实调用

- 结果：`EMBED_LIVE_OK model=qwen3.7-text-embedding dim=1024 elapsedMs=123`
- 原始摘要：`../embedding-live.txt`；命令：`EMBEDDING_LIVE_TEST=true mvn test -Dtest=EmbeddingLiveTest`
- 接口事实：该工作空间地址仅支持 DashScope 原生路径 `/services/embeddings/text-embedding/text-embedding`；OpenAI 兼容 `/embeddings` 返回 404，因此使用 `DashScopeEmbeddingClient` 适配。

## 2. 知识库预热与 10 组同义查询对比

- 启动预热：`[embedding] 预热完成，共 27 条，模型 qwen3.7-text-embedding`，见 `server-log-summary.txt`。
- 在线评估：`RAG_EVAL_LIVE=true mvn test -Dtest=RagEvalLiveTest`，结果见 `rag-eval.txt`。
  - 关键词路命中：**0/10**
  - 混合检索命中：**10/10**（RRF 融合后取 top-3）

## 3. 流式对话与线程验证

- 线程名：`[chat] stream start ... thread=chat-1`、`[Tool:search_attractions]` 运行于 `chat-2`、`[chat] stream completed ... thread=chat-2`；回调与工具均调度回 `chatExecutor`。
- 基础三轮：`chat-turn1-sse.txt`、`chat-turn2-tool-sse.txt`、`chat-turn3-history-sse.txt`。
- 同轮多工具连续 10 次：每次均调用 `search_attractions` 与 `get_weather` 且收到 `done`，无解析失败；明细见 `multi-tool-10-summary.txt` 与 `multi-tool-run-01.txt` 至 `multi-tool-run-10.txt`。
- 带工具历史的下一轮：不调用工具，直接根据上文回答北京美食与天气；见 `followup-context-sse.txt`。
- 检索问答 SSE：`帝都有哪些皇家建筑` 回答提到故宫博物院与天坛公园，未调用工具；见 `rag-sse.txt`。

## 4. 前端构建与页面联调

- `npm run build` 成功；预览服务启动于 `http://127.0.0.1:5173`。
- 无头浏览器检查：首页渲染、详情缺参提示、带参详情生成、对话普通流式通过；工具卡片为当时版本记录，后续按负责人要求已移除（见 `fix-chat-ui-check.txt` 与本文件“界面问题复验”）；见 `frontend-pages.txt`、`frontend-detail-result.txt`、`frontend-chat-ui.txt`。
- 修复内容：删除预读首帧；增加跨分块行缓冲；校验 HTTP 状态；完成事件去重；接口地址支持 `VITE_API_BASE_URL`。

## 5. 自动测试

`cd travel-java-server && mvn clean package`

结果：**Tests run: 24, Failures: 0, Errors: 0, Skipped: 2**（当时记录；新增 `TravelPlannerTest` 3 项后当前为 **27 个用例、25 通过、2 个在线用例默认跳过**，见 `docs/回归记录.md`）。

## 界面问题复验（2026-12-29 晚）

- 行程生成：`TravelPlanner` 增加完整性校验；实测杭州 1 天 800 元返回有效行程（96.2s），同参数二次调用 11ms 命中缓存且仅落库 1 条；见 `fix-recommend-hangzhou.json`、`fix-recommend-second.json`。
- 对话输出：工具实际执行时 SSE 不再包含“工具调用中 / 工具执行 / 工具名”，最终回答为直接结论；见 `fix-chat-tool-explicit.txt`、`fix-chat-ui-check.txt`。
- 首页选择城市：弹层改为可滚动网格列表，无头浏览器验证 `scrollHeight=494 > clientHeight=304`、`overflow-y=auto`、可滚动并成功从首页跳转到杭州 1 天 800 元详情页；见 `fix-frontend-check.txt`。
- 原 `v2-final` 标签已按要求从本地与远端删除，仓库当前无标签。
