-- =============================================================
-- 智能旅游助手 · 数据库 Schema（H2 / MySQL 兼容）
-- =============================================================

DROP TABLE IF EXISTS users;
DROP TABLE IF EXISTS chat_message;
DROP TABLE IF EXISTS chat_session;
DROP TABLE IF EXISTS trip_plan;
DROP TABLE IF EXISTS attraction_kb;

-- 用户表：登录认证与用户归属；密码只保存 BCrypt 哈希
CREATE TABLE users (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    username        VARCHAR(50)  NOT NULL UNIQUE,
    password_hash   VARCHAR(100) NOT NULL,
    nickname        VARCHAR(50),
    role            VARCHAR(20)  DEFAULT 'USER',
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP
);

-- 会话表：每次"开始一段对话"创建一个 session
CREATE TABLE chat_session (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id      VARCHAR(50)  NOT NULL UNIQUE,
    title           VARCHAR(200) DEFAULT '新对话',
    user_id         VARCHAR(50)  DEFAULT 'guest',
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_session_user ON chat_session(user_id, updated_at DESC);

-- 会话消息表：支持多轮对话与上下文
CREATE TABLE chat_message (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id      VARCHAR(50)  NOT NULL,
    role            VARCHAR(20)  NOT NULL,  -- system / user / assistant / tool
    content         TEXT,
    tool_name       VARCHAR(50),
    tool_call_id    VARCHAR(50),
    tool_calls      TEXT,                   -- JSON：assistant 发出的工具调用
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_msg_session ON chat_message(session_id, created_at);

-- 行程规划持久化
CREATE TABLE trip_plan (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    plan_id         VARCHAR(50)  NOT NULL UNIQUE,
    city            VARCHAR(50)  NOT NULL,
    days            INT          NOT NULL,
    budget          DOUBLE       NOT NULL,
    total_budget    DOUBLE,
    plan_json       TEXT         NOT NULL,  -- LLM 返回的完整结构化 JSON
    tips            TEXT,                    -- 用换行分隔的多条提示
    warnings        TEXT,                    -- 用换行分隔的多条注意
    user_id         VARCHAR(50)  DEFAULT 'guest',
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_trip_user ON trip_plan(user_id, created_at DESC);

-- 景点知识库（简易 RAG 数据源）
CREATE TABLE attraction_kb (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    city            VARCHAR(50)  NOT NULL,
    name            VARCHAR(100) NOT NULL,
    category        VARCHAR(50),             -- 景点 / 美食 / 交通 / 住宿
    description     TEXT,
    tags            VARCHAR(500),            -- 逗号分隔的关键词
    rating          DECIMAL(3,1),
    embedding       TEXT                     -- 向量检索用：JSON 数组文本，启动时由预热任务写入
);
CREATE INDEX idx_kb_city ON attraction_kb(city);