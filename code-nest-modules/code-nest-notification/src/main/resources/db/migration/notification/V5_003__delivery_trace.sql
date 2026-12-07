ALTER TABLE notification_delivery_job
    ADD COLUMN trace_id CHAR(32) NULL,
    ADD KEY idx_delivery_trace(trace_id);
