CREATE TABLE counter_recovery_value (
    recovery_id BIGINT NOT NULL,
    metric VARCHAR(48) NOT NULL,
    target_id BIGINT NOT NULL,
    exact_value BIGINT NOT NULL,
    PRIMARY KEY(recovery_id,metric,target_id),
    KEY idx_recovery_target(recovery_id,target_id)
) ENGINE=InnoDB;
