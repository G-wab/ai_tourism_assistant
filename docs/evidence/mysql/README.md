# MySQL 持久化迁移验收（P0，2026-12-30）

- 变更：运行环境数据源由 H2 内存库切换为 MySQL；初始化脚本位于 `docker/mysql/init/`；测试仍使用 H2 内存库。
- 验证环境：本机 MySQL **9.6.0** 隔离临时实例（127.0.0.1:3307，数据目录临时创建，验收后已停止并清理）；`docker-compose.yml` 面向 MySQL 8.0，当前机器 Docker 守护进程未运行，未直接执行 compose，但使用了与 compose 相同的一份 `01-schema.sql` / `02-data.sql` 在 MySQL 9.6 上完成等价验证。
- 应用启动参数：`MYSQL_PORT=3307`、`MYSQL_DB=travel_assistant`、`MYSQL_USER=travel`、`MYSQL_PASSWORD=travel_pass`（仅本地测试值，不在仓库中保存真实密钥）。

## 1. 初始化脚本

| 步骤 | 结果 | 证据 |
|---|---|---|
| 执行 `01-schema.sql` | 4 张表创建成功：`chat_session`、`chat_message`、`trip_plan`、`attraction_kb`；脚本不含 `DROP TABLE`，支持 `CREATE TABLE IF NOT EXISTS` | 数据库 `SHOW TABLES` 核对 |
| 执行 `02-data.sql` | `attraction_kb` 27 条、`chat_session` 默认欢迎会话 1 条 | `mysql-db-before-restart.txt` |
| 字符集 | 脚本显式 `SET NAMES utf8mb4`，库/表使用 `utf8mb4`，解决中文默认值在非 utf8mb4 会话下的导入问题 | `01-schema.sql`、`02-data.sql` |

## 2. 应用启动与真实调用

| 场景 | 结果 | 证据 |
|---|---|---|
| 应用连接 MySQL 启动 | 启动成功（约 9–12s），日志出现 `HikariPool`；未执行 `DROP TABLE` 或种子 INSERT | `manual-verify-restart.log`（运行期临时日志，不入库） |
| 启动向量预热 | 27/27 条成功写入 MySQL，`embedding IS NOT NULL` 计数 27 | `mysql-db-before-restart.txt` |
| `POST /recommend` 杭州 1 天/800 元 | HTTP 200，耗时 **94.64s**，`success=true`，`dailyItinerary` 1 天有效；`trip_plan` 新增 1 条 | `mysql-recommend.json`、`mysql-db-before-restart.txt` |
| `POST /chat` 新会话 `mysql-e2e` | HTTP 200，SSE `done=true`，耗时 2.76s；`chat_session` 新增 1、`chat_message` 新增 2 | `mysql-chat-sse.txt`、`mysql-db-before-restart.txt` |
| 首次运行后的库内计数 | kb=27、embedded=27、sessions=2、trips=1、messages=2 | `mysql-db-before-restart.txt` |

## 3. 重启后持久化验证

停止应用进程后重新启动（不调用生成接口，仅查询）：

| 检查项 | 重启后结果 | 结论 |
|---|---|---|
| 库内计数 | kb=27、embedded=27、sessions=2、trips=1、messages=2，与重启前逐项一致 | 通过，无清库/无重复初始化 |
| `GET /api/travel/plans` | 返回 1 条，城市为杭州 | 通过 |
| `GET /api/travel/sessions` | 返回 2 条：`mysql-e2e`、`welcome` | 通过 |
| 启动日志 | 无 `DROP TABLE`、无重复种子 INSERT；应用正常启动并完成向量预热 | 通过 |

原始文件：`mysql-db-before-restart.txt`、`mysql-db-after-restart.txt`、`mysql-plans-after-restart.json`、`mysql-sessions-after-restart.json`、`mysql-hello.json`。

## 4. 回归

- `cd travel-java-server && mvn clean package`：`Tests run: 27, Failures: 0, Errors: 0, Skipped: 2`，`BUILD SUCCESS`；全部测试通过 `application-test.yml` 使用 H2，不依赖本机 MySQL。
- 前端未改动，无回归项。

> 说明：本机 3306 的 MySQL 服务上，提供的 `root` 凭据连接被拒绝（1045），因此未改动该实例，改用隔离临时实例完成验收；`docker compose` 使用的 MySQL 8.0 与验证的 MySQL 9.6 在本文所用语法范围内兼容（`CREATE TABLE IF NOT EXISTS`、`AUTO_INCREMENT`、`TEXT`、`TIMESTAMP`、`utf8mb4`）。
