ALTER TABLE follow_actor_lock
    ADD COLUMN graph_version BIGINT NOT NULL DEFAULT 0;
