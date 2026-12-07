ALTER TABLE follow
    ADD COLUMN notify_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN notify_enabled_since DATETIME(6) NULL,
    ADD COLUMN version INT NOT NULL DEFAULT 0,
    ADD INDEX idx_author_notify_follower (author_id, notify_enabled, follower_id);

CREATE TABLE follow_actor_lock (
    follower_id BIGINT NOT NULL PRIMARY KEY,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
