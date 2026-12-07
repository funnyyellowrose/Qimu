ALTER TABLE article MODIFY COLUMN published_at DATETIME(6) NULL,
    ADD INDEX idx_author_public_time (author_id,status,moderation_status,deleted,published_at,id);
