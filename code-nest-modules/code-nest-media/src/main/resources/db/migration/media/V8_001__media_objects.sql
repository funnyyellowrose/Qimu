CREATE TABLE media_object (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    purpose VARCHAR(16) NOT NULL,
    object_key VARCHAR(128) NOT NULL,
    state VARCHAR(16) NOT NULL,
    width INT NOT NULL,
    height INT NOT NULL,
    byte_size BIGINT NOT NULL,
    sha256 CHAR(64) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_media_key(object_key),
    KEY idx_media_owner(owner_id,id),
    KEY idx_media_state(state,id)
) ENGINE=InnoDB;
