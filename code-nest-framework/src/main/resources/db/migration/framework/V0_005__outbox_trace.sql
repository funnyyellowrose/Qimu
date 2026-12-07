-- 旧消息默认版本 1；追踪元数据不改变既有事件载荷及类名。
ALTER TABLE mq_outbox
    ADD COLUMN trace_id CHAR(32) NULL,
    ADD COLUMN schema_version INT NOT NULL DEFAULT 1,
    ADD KEY idx_outbox_trace(trace_id);
