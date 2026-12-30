# 最终代码端到端验收报告（2026-12-29）

- 代码提交：`f1af960`（最终验收开始前；后续仅更新文档与个人页版本文案）
- 环境：Windows / JDK 25 / Spring Boot 4.0.6 / Spring AI 2.0.1 / 本地 Ollama `qwen3:8b`（`reasoning_effort=none`）/ 百炼 `qwen3.7-text-embedding`
- 服务：后端 `http://localhost:3200`，前端预览 `http://127.0.0.1:5173`，知识库预热 27/27
- 说明：本次端到端验收基于迁移前的 H2 内存库（每次重启清空）；MySQL 持久化 P0 验收见 `docs/evidence/mysql/README.md`（2026-12-30）；以下均来自同一持续运行的进程，原始日志见同目录文件

## 1. 九类场景验收

| # | 场景 | 输入要点 | 期望 | 实际 | 耗时 | 结论 | 原始文件 |
|---|---|---|---|---|---|---|---|
| 1 | 行程生成成功 | `POST /recommend` `{"city":"杭州","days":1,"budget":800}` | 返回完整行程且写入行程表 | `success=true`，city=杭州、days=1、totalBudget=800，`dailyItinerary` 1 天、含上午/下午/晚上；`/plans` 由 0 变 1 | 103.82s | 通过 | `final-recommend-1.json`、`final-plans-before.json`、`final-plans-after-first.json` |
| 2 | 参数校验 | 同接口 `days=0` | 拒绝并返回业务码 400 | HTTP 200 + 业务码 `code=400`、`message=天数不能小于1`、`success=false`（沿用 v2 契约） | 约 0.01s | 通过 | `final-validation.json` |
| 3 | 缓存命中 | 同参数第二次 `POST /recommend` | 不重新调用模型、不新增落库、耗时 <100ms | 响应与首次一致；耗时 0.012s；`/plans` 仍为 1；日志 `[recommend] persisted planId` 仅 1 次 | 0.012s | 通过 | `final-recommend-2.json`、`final-plans-after-second.json`、`final-server-log-summary.txt` |
| 4 | 普通流式 | `POST /chat` 新会话 `final-basic`：`你好，只回复收到` | SSE 正常流式输出、`done` 结束、无错误 | `done=true`、无 error、回答“收到”，不含工具过程文案 | 2.73s | 通过 | `final-chat-basic-sse.txt` |
| 5 | 单工具调用 | 新会话 `final-tool`：`北京有什么美食？请调用工具查询，然后用一句话回答` | 执行 `search_attractions`，只输出最终回答 | 日志 `[Tool:search_attractions] hits=2`；SSE 无工具过程文案；回答“全聚德烤鸭和炸酱面…” | 10.30s | 通过 | `final-chat-single-tool-sse.txt`、`final-server-log-summary.txt` |
| 6 | 同轮多工具稳定性 | 连续 20 次新会话，要求同时调用 `search_attractions` 与 `get_weather` | 每次两工具均执行、有 `done`、无解析失败、无工具过程泄漏 | **20/20 通过**；每次 `searchTool=1 weatherTool=1 done=1 error=0 notice=0`；耗时 12.08s–16.40s | 见汇总 | 通过 | `multi-tool-20-summary.txt`、`final-multi-tool-01.txt` 至 `final-multi-tool-20.txt` |
| 7 | 多轮工具上下文 | 同会话 `final-tool` 追问：`刚才查到的北京美食是什么？不要调用工具，一句话回答` | 沿用上一轮工具结果，不重复调用工具 | 未新增工具调用；回答“全聚德烤鸭和炸酱面”；`done=true` | 3.89s | 通过 | `final-chat-followup-sse.txt` |
| 8 | 混合 RAG 同义词 | 10 组同义查询在线评估；另走 `/chat` 问“帝都有哪些皇家建筑？请用一两句话介绍” | 混合检索优于纯关键词；回答命中相关知识 | 预热 27/27；关键词 0/10、混合 10/10；SSE 回答提到故宫博物院与天坛公园，且未调用工具 | 评估 15.65s；SSE 7.63s | 通过 | `final-rag-eval.txt`、`final-rag-answer-sse.txt` |
| 9 | 行程列表与会话写入 | 各阶段 `GET /plans`、`GET /sessions` | 行程落库 1 条且不重复；会话可列出 | `/plans` 0 → 1 → 1；`/sessions` 返回 4 条（默认欢迎会话 + `final-basic`、`final-tool`、`final-rag`） | <0.1s | 通过 | `final-plans-after-second.json`、`final-sessions.json` |

## 2. 日志核对

- 服务启动：`Started TravelJavaServerApplication`，Embedding 预热 27/27。
- 工具执行：`[Tool:search_attractions]` 共 21 次（1 次单工具 + 20 次多工具）；`[Tool:get_weather]` 共 20 次（全部来自 20 次多工具）。
- 流式完成：`[chat] stream completed` 共 24 次（基础 1 + 单工具 1 + 追问 1 + RAG 1 + 多工具 20）。
- 错误：摘要日志中 `ERROR` / `Exception` 计数为 0。
- 工具配对的落库顺序在日志中可见：assistant(tool_calls) → tool 记录 → assistant 最终回答。

## 3. 复现命令

```bash
cd travel-java-server
mvn clean package
LLM_API_KEY=ollama SPRING_AI_OPENAI_CHAT_OPTIONS_REASONING_EFFORT=none \
  java -jar target/travel-java-server-0.0.1-SNAPSHOT.jar \
  > ../docs/evidence/final/manual-verify-server.log 2>&1
cd ../docs/evidence/final
bash run-e2e-basic.sh
bash run-multitool-20.sh
cd ../../../travel-java-server && RAG_EVAL_LIVE=true mvn -B test -Dtest=RagEvalLiveTest
```

> 注：真实耗时与回答文本受本机 CPU、Ollama 负载与模型随机性影响；结构、工具调用次数、缓存命中、落库数量为可重复判据。`manual-verify-server.log` 为运行期临时日志，已被 `.gitignore` 忽略，不随仓库提交。
