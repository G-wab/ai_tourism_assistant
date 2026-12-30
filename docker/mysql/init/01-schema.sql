SET NAMES utf8mb4;

-- MySQL 8 初始化脚本：仅在数据卷首次创建时执行（docker-entrypoint-initdb.d）
-- 注意：不包含 DROP TABLE，避免重复启动清空业务数据

CREATE TABLE IF NOT EXISTS users (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    username        VARCHAR(50)  NOT NULL UNIQUE,
    password_hash   VARCHAR(100) NOT NULL,
    nickname        VARCHAR(50),
    role            VARCHAR(20)  DEFAULT 'USER',
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS chat_session (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id      VARCHAR(50)  NOT NULL UNIQUE,
    title           VARCHAR(200) DEFAULT '新对话',
    user_id         VARCHAR(50)  DEFAULT 'guest',
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_session_user (user_id, updated_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS chat_message (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id      VARCHAR(50)  NOT NULL,
    role            VARCHAR(20)  NOT NULL,
    content         TEXT,
    tool_name       VARCHAR(50),
    tool_call_id    VARCHAR(50),
    tool_calls      TEXT,
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_msg_session (session_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS trip_plan (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    plan_id         VARCHAR(50)  NOT NULL UNIQUE,
    city            VARCHAR(50)  NOT NULL,
    days            INT          NOT NULL,
    budget          DOUBLE       NOT NULL,
    total_budget    DOUBLE,
    plan_json       TEXT         NOT NULL,
    tips            TEXT,
    warnings        TEXT,
    user_id         VARCHAR(50)  DEFAULT 'guest',
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_trip_user (user_id, created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS attraction_kb (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    city            VARCHAR(50)  NOT NULL,
    name            VARCHAR(100) NOT NULL,
    category        VARCHAR(50),
    description     TEXT,
    tags            VARCHAR(500),
    rating          DECIMAL(3,1),
    embedding       TEXT,
    INDEX idx_kb_city (city)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
