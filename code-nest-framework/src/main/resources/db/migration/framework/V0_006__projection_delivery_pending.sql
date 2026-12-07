CREATE TABLE projection_delivery_pending (
    message_id BIGINT NOT NULL PRIMARY KEY,
    consumer VARCHAR(128) NOT NULL,
    article_id BIGINT NOT NULL,
    KEY idx_projection_article (article_id)
) ENGINE=InnoDB;
