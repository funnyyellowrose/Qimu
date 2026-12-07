ALTER TABLE `user` ADD COLUMN email VARCHAR(254) NULL, ADD COLUMN email_verified BOOLEAN NOT NULL DEFAULT FALSE,
    ADD UNIQUE KEY uk_user_email(email);
CREATE TABLE email_request_guard (
    guard_key VARCHAR(80) PRIMARY KEY,
    requested_at DATETIME(6) NOT NULL
) ENGINE=InnoDB;
CREATE TABLE email_challenge (
    id BIGINT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    purpose VARCHAR(16) NOT NULL,
    target_email VARCHAR(254) NOT NULL,
    auth_version BIGINT NOT NULL,
    token_hash CHAR(64) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    consumed BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_email_token(token_hash),
    KEY idx_email_challenge_user(user_id,purpose,id)
) ENGINE=InnoDB;
CREATE TABLE email_delivery (
    id BIGINT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    payload_cipher MEDIUMTEXT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    error_type VARCHAR(128) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    sent_at DATETIME(6) NULL,
    KEY idx_email_dispatch(status,next_attempt_at,id),
    KEY idx_email_owner(user_id,id)
) ENGINE=InnoDB;
