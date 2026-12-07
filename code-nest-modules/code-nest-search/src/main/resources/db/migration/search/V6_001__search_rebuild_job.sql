CREATE TABLE search_rebuild_job (
    id BIGINT PRIMARY KEY,
    operator_id BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL,
    source_indices TEXT NULL,
    target_index VARCHAR(255) NULL,
    imported BIGINT NOT NULL DEFAULT 0,
    error_type VARCHAR(128) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    finished_at DATETIME(6) NULL
) ENGINE=InnoDB;
