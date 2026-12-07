ALTER TABLE article_stat ADD COLUMN projection_epoch BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN projection_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE user_stat ADD COLUMN projection_epoch BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN projection_version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE comment_stat ADD COLUMN projection_epoch BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN projection_version BIGINT NOT NULL DEFAULT 0;
