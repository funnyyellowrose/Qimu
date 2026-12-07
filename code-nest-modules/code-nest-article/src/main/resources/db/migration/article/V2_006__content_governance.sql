ALTER TABLE article
    ADD COLUMN moderation_status VARCHAR(16) NOT NULL DEFAULT 'VISIBLE',
    ADD COLUMN moderation_reason VARCHAR(500) NULL,
    ADD COLUMN publish_revision BIGINT NOT NULL DEFAULT 0;
UPDATE article SET publish_revision=1 WHERE status=1 OR published_at IS NOT NULL;
ALTER TABLE comment
    ADD COLUMN moderation_status VARCHAR(16) NOT NULL DEFAULT 'VISIBLE',
    ADD COLUMN moderation_reason VARCHAR(500) NULL,
    ADD COLUMN version INT NOT NULL DEFAULT 0;
