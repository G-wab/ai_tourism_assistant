# Day 1 验收结论（2026-12-28）

**项目**：AI 旅游助手 v3 迁移　**分支**：`feature/v3`　**基线**：`v2-final`　**提交**：`7a02240`

## 验收结论：**有条件通过**

Day 1 的 P0/P1 核心任务已完成并提交，构建与真实接口验证均通过；但按原 Day 1 验收口径仍有 **2 项未闭环**：
① Embedding 真实调用未验证（仅 Bean 装配）；② Spring AI 框架托管工具循环未实跑（计划并入 Day 2 T3 验证）。
仓库工作区干净，无密钥与大文件入库。

## 一、交付项核对

| 交付项 | 状态 | 验收依据 |
|---|---|---|
| Git 基线与卫生 | ✅ 完成 | `.gitignore`、首次提交、`v2-final` tag、`feature/v3`；排除 `node_modules/target/edge-profile/.idea/.workbuddy/test-out` |
| T1 行程生成迁移 Spring AI | ✅ 完成 | `TravelPlanner` 走 `ChatClient.entity()`；`/recommend` 真实返回结构化行程并落库 |
| T5 行程缓存 | ✅ 完成 | 同参数二次调用 35ms 命中、结果一致、不重复落库；失败结果不缓存（单测） |
| T2 三工具 `@Tool` 迁移 | ✅ 代码/发现完成 | 3 个工具被 `MethodToolCallbackProvider` 发现；旧 `Tool` 实现保留，旧类标 `@Deprecated`；旧链路工具调用回归通过 |
| 多轮上下文修复（后端） | ✅ 完成 | 最新 8 条窗口、assistant `tool_calls` 与 tool 成对重建、孤立/不完整工具消息过滤；5 个单测 + 真实三轮 `/chat` 冒烟 |
| README 骨架 | ✅ 完成 | 架构、启动、环境变量、接口、Day 1 结果、已知限制、Day 2/3 路线 |
| 端到端证据 | ✅ 完成 | `docs/evidence/day1/`（20 个文件，含成功样本与失败尝试日志） |
| G1：Embedding 真实调用 | ⚠️ 未完成 | 仅有 `EmbeddingModel` Bean 装配测试；本地 Ollama 无 embedding 模型且未配置远程 Key |
| G1/T2：Spring AI 工具循环实调 | ⚠️ 部分 | 已验证 `@Tool` 可被发现、工具逻辑可执行；框架托管调用待 T3（Day 2） |

## 二、构建与真实接口结果

- `mvn clean package`：**BUILD SUCCESS**，**15 个测试全部通过**（上下文 5、缓存 2、Spring AI 装配/配置 2、工具发现 1、旧工具 4、上下文加载 1）。
- 真实环境：本地 Ollama `qwen3:8b`（`reasoning_effort=none`）。

| 场景 | 结果 |
|---|---|
| `POST /recommend`（杭州 / 1 天 / 800）首次 | HTTP 200，**67.95s**，`success=true`，含行程/预算/提示，落库 1 条 |
| 同参数第二次 | **35.18ms**，结果一致，`persisted` 仅 1 次，`/plans` 仍 1 条 |
| 参数校验（`days=0`） | HTTP 200 + 业务码 `code=400`（`天数不能小于1`），沿用 v2 契约 |
| `/chat` 三轮冒烟 | 15.34s 普通回复 → 93.36s 调用 `search_attractions` → 39.27s 带工具历史继续对话，全程 HTTP 200 无协议报错 |

**G1 关键实测发现（需在 Day 3 回改 v3 文档）**：
1. Spring AI 2.0.1 的 `base-url` **必须带 `/v1`**，按文档不带 `/v1` 会 404。
2. 请求级超时默认 60s 且 `chat.options.timeout` 未生效；已通过 ChatClient `defaultOptions(timeout/maxRetries)` + `OpenAiHttpClientBuilderCustomizer` 修复，300s 下行程生成成功。

## 三、未完成项与边界

- **不在 Day 1 范围**：T3 流式迁移、T4 混合 RAG（Day 2）；README 定稿、文档纠偏、全量回归与 `v3.0` tag（Day 3）；前端未启动验证。
- **已知遗留**：`/chat` 仍为裸线程 + 手写工具循环；RAG 仍为整句 LIKE；H2 重启丢数据；Structured Output 会把 `error/rawResponse` 字段一并要求模型输出。

## 四、放行条件与下一步

1. **Day 2 开始前 30 分钟内**：确认可用 Embedding 服务/Key 并补一次真实 embedding 调用证据（T4 前置）。
2. **并入 Day 2 T3**：用最小 Spring AI `.tools(...)` 调用完成框架侧工具执行验证并补证据。
3. 其余按原计划进入 Day 2（T3 + T4 + 联调），不改变 Day 2 末 G2 关口。

**签署结论**：Day 1 核心交付通过；上述 2 项闭环后视为完全通过。证据索引见 `docs/evidence/day1/README.md`。
