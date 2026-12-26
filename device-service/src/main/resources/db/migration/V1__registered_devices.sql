CREATE TABLE household_room (
    id CHAR(36) CHARACTER SET ascii PRIMARY KEY,
    household_id CHAR(36) CHARACTER SET ascii NOT NULL,
    name VARCHAR(100) NOT NULL,
    UNIQUE (household_id, name),
    UNIQUE (household_id, id)
);

-- Keep household records unreachable from the legacy userId-based device endpoints.
CREATE TABLE registered_device (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    device_key CHAR(36) CHARACTER SET ascii NOT NULL UNIQUE,
    household_id CHAR(36) CHARACTER SET ascii NOT NULL,
    room_id CHAR(36) CHARACTER SET ascii,
    name VARCHAR(100) NOT NULL,
    device_type VARCHAR(32) NOT NULL,
    manufacturer VARCHAR(100),
    model VARCHAR(100),
    firmware_version VARCHAR(128),
    rated_voltage_v DECIMAL(12,3),
    rated_current_a DECIMAL(12,3),
    rated_power_w DECIMAL(12,3),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    last_seen_at TIMESTAMP(3) NULL,
    INDEX household_devices (household_id, active),
    FOREIGN KEY (household_id, room_id) REFERENCES household_room(household_id, id)
);

CREATE TABLE device_capability (
    device_id BIGINT NOT NULL,
    capability VARCHAR(32) NOT NULL,
    PRIMARY KEY (device_id, capability),
    FOREIGN KEY (device_id) REFERENCES registered_device(id)
);
