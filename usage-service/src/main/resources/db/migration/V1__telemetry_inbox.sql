CREATE TABLE energy_event (
    seq BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id CHAR(36) CHARACTER SET ascii NOT NULL UNIQUE,
    home_id CHAR(36) CHARACTER SET ascii NOT NULL,
    device_key CHAR(36) CHARACTER SET ascii NOT NULL,
    measured_ms BIGINT NOT NULL,
    counter_wh DECIMAL(20,6) NOT NULL,
    delta_wh DECIMAL(20,6) NOT NULL,
    quality VARCHAR(12) NOT NULL,
    whole BOOLEAN NOT NULL,
    payload LONGTEXT NOT NULL,
    projected BOOLEAN NOT NULL DEFAULT FALSE,
    UNIQUE (device_key, measured_ms),
    INDEX by_home (home_id, measured_ms),
    INDEX pending (projected, seq)
);
