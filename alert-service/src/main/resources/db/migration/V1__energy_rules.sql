CREATE TABLE energy_rule (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    home_id CHAR(36) CHARACTER SET ascii NOT NULL,
    device_id BIGINT,
    metric VARCHAR(16) NOT NULL,
    period_type VARCHAR(16) NOT NULL,
    threshold_value DECIMAL(20,6) NOT NULL,
    cooldown_seconds INT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    breached BOOLEAN NOT NULL DEFAULT FALSE,
    last_trigger_ms BIGINT,
    period_key VARCHAR(12),
    INDEX home_rules(home_id,enabled)
);

CREATE TABLE evaluated_event (
    event_id CHAR(36) CHARACTER SET ascii PRIMARY KEY
);

CREATE TABLE energy_alert (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    rule_id BIGINT NOT NULL,
    event_id CHAR(36) CHARACTER SET ascii NOT NULL,
    observed DECIMAL(24,9) NOT NULL,
    threshold_value DECIMAL(20,6) NOT NULL,
    measured_at VARCHAR(40) NOT NULL,
    delivery VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    UNIQUE (rule_id, event_id),
    FOREIGN KEY (rule_id) REFERENCES energy_rule(id),
    INDEX deliveries(delivery,id)
);
