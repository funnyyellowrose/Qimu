ALTER TABLE category ADD COLUMN enabled BOOLEAN NOT NULL DEFAULT TRUE, ADD COLUMN version INT NOT NULL DEFAULT 0;
ALTER TABLE tag ADD COLUMN enabled BOOLEAN NOT NULL DEFAULT TRUE, ADD COLUMN version INT NOT NULL DEFAULT 0;
CREATE TABLE content_report (
    id BIGINT PRIMARY KEY,
    reporter_id BIGINT NOT NULL,
    target_type VARCHAR(16) NOT NULL,
    target_id BIGINT NOT NULL,
    reason VARCHAR(16) NOT NULL,
    detail VARCHAR(500) NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    outcome VARCHAR(16) NULL,
    operator_id BIGINT NULL,
    note VARCHAR(500) NULL,
    version INT NOT NULL DEFAULT 0,
    open_target BIGINT GENERATED ALWAYS AS (CASE WHEN status='OPEN' THEN target_id ELSE NULL END) STORED,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    resolved_at DATETIME(6) NULL,
    UNIQUE KEY uk_open_report(reporter_id,target_type,open_target),
    KEY idx_report_status(status,id),
    KEY idx_report_owner(reporter_id,id)
) ENGINE=InnoDB;
