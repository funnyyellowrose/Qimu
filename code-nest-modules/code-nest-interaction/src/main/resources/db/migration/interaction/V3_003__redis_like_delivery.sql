CREATE TABLE like_write_route (
    article_id BIGINT PRIMARY KEY,
    author_id BIGINT NULL,
    generation BIGINT NOT NULL DEFAULT 0,
    mode VARCHAR(12) NOT NULL DEFAULT 'LEGACY'
) ENGINE=InnoDB;
CREATE TABLE like_command_receipt (
    bucket INT NOT NULL,
    stream_ms BIGINT NOT NULL,
    stream_seq BIGINT NOT NULL,
    prev_ms BIGINT NOT NULL,
    prev_seq BIGINT NOT NULL,
    generation BIGINT NOT NULL,
    article_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    request_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    desired BOOLEAN NOT NULL,
    delta TINYINT NOT NULL,
    PRIMARY KEY (bucket, stream_ms, stream_seq),
    UNIQUE KEY uk_like_request (user_id, article_id, request_id),
    UNIQUE KEY uk_like_predecessor (bucket, prev_ms, prev_seq)
) ENGINE=InnoDB;
CREATE TABLE like_relation_version (
    user_id BIGINT NOT NULL,
    article_id BIGINT NOT NULL,
    generation BIGINT NOT NULL,
    stream_ms BIGINT NOT NULL,
    stream_seq BIGINT NOT NULL,
    PRIMARY KEY (user_id, article_id)
) ENGINE=InnoDB;
CREATE TABLE like_stream_progress (
    bucket INT PRIMARY KEY,
    stream_ms BIGINT NOT NULL DEFAULT 0,
    stream_seq BIGINT NOT NULL DEFAULT 0
) ENGINE=InnoDB;
CREATE TABLE like_route_cutoff (
    article_id BIGINT NOT NULL, bucket INT NOT NULL,
    stream_ms BIGINT NOT NULL, stream_seq BIGINT NOT NULL,
    PRIMARY KEY(article_id,bucket)
) ENGINE=InnoDB;
