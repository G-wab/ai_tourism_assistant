# 历史回看闭环证据（2026-12-30，P0）

## 改动摘要

- 后端新增两个只读接口，并补上原来缺失的归属校验：
  - `GET /api/travel/sessions/{sessionId}/messages`：先 `verifySessionOwnership`（他人会话 403），只返回 `user` / `assistant` 的最终文本；过滤 `tool` 记录、空的占位消息与带 `tool_calls` 的中间轮 assistant 消息；客户端生成但尚未落库的 sessionId 返回空列表。
  - `GET /api/travel/plans/{planId}`：按 `planId` + 当前用户查询并解析落库的 `plan_json`，返回与 `/recommend` 相同结构；他人行程与不存在统一返回 404（`planId` 形如 `tp-时间戳` 可猜测，避免被遍历探测）。
  - 删除原 `TravelService.getTripById(planId)`（只按 planId 查、无归属条件），替换为 `getPlanDetail(planId, userId)`。
- 前端：
  - `Chat.vue`：进入页面按当前 `sessionId` 加载历史；历史弹层切换会话时加载对应消息；AI 回复过程中禁止切换会话。
  - `Profile.vue`：历史行程点击改为跳转 `/detail?planId=...`。
  - `Detail.vue`：支持 `?planId=` 只读回看（不再调用 `/recommend` 重新生成）；错误页“重试”按当前模式重试。

## 验证结果

| 验证 | 命令 / 方式 | 结果 |
|---|---|---|
| 后端完整构建与测试 | `cd travel-java-server && mvn -B clean package` | `Tests run: 43, Failures: 0, Errors: 0, Skipped: 4`，`BUILD SUCCESS`（39 通过、4 个在线用例默认跳过） |
| 新增接口契约测试 | `HistoryApiTest`（MockMvc，2 项） | 会话消息 401 / 403 / 200 且只含 2 条最终文本；行程 401 / 他人 404 / 本人 200 / 不存在 404 |
| 归属与过滤单测 | `UserIsolationTest` 新增 2 项 | 过滤 tool、空 content、`tool_calls` 占位消息；他人会话抛 `SessionAccessDeniedException`；他人行程与不存在均抛 `ResourceNotFoundException` |
| 真实接口联调 | 本机 MySQL 9.6（3306）+ 运行中 jar（3200） | 8 个场景全部符合预期，见 `live-api.txt` |
| 前端构建 | `cd travel-h5-java && npm run build` | 构建成功 |
| CI 配置 | `.github/workflows/ci.yml` | 后端 JDK 17 `mvn -B test` + 前端 Node 22 `npm ci && npm run build` |

## 联调说明

- 联调前对本机 3306 的 `travel_assistant` 旧库执行了 `docker/mysql/migrations/20261230_add_users.sql`（仅新增 `users` 表，不清空业务数据）。
- 联调创建临时用户 `e2e_hist_a` / `e2e_hist_b`、会话 `e2e-history-live`、行程 `e2e-plan-live`，结束后全部删除；`live-api.txt` 末尾的清理校验 4 项均为 0。
- `live-api.txt` 省略了真实 JWT 与密码，仅保留请求结果与业务数据。

## 文件

- `live-api.txt`：未登录 401、他人会话 403、本人会话 200（4 条落库只返回 2 条最终文本）、新 sessionId 空列表、他人行程 404、本人行程 200、不存在行程 404 与清理校验。

## 已知边界

- 历史消息一次性最多返回最近 200 条（`TravelService.listSessionMessages` 的 `limit` 参数）。
- 历史回看前端尚未做浏览器自动化验证，接口行为由 MockMvc 与真实联调覆盖。
- `tool` 记录与 `tool_calls` 不返回前端，仍完整保留在数据库中供多轮上下文重建使用。
