-- 与 com.tianji.aigc.entity.ChatSession 对应的最小可用表结构。
-- 如果配套虚拟机已经存在 tj_aigc 库与 chat_session 表，不要重复建库或覆盖数据。
CREATE DATABASE IF NOT EXISTS tj_aigc
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

USE tj_aigc;

CREATE TABLE IF NOT EXISTS chat_session
(
    id          BIGINT       NOT NULL COMMENT '主键',
    session_id  VARCHAR(64)  NOT NULL COMMENT '会话ID',
    user_id     BIGINT       NOT NULL COMMENT '用户ID',
    title       VARCHAR(200) NULL COMMENT '会话标题',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    creater     BIGINT       NULL COMMENT '创建人',
    updater     BIGINT       NULL COMMENT '更新人',
    PRIMARY KEY (id),
    UNIQUE KEY uk_chat_session_session_id (session_id),
    KEY idx_chat_session_user_update (user_id, update_time)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = 'AI助手会话';
