ALTER TABLE household
    ADD state_code VARCHAR(2),
    ADD discom_code VARCHAR(32),
    ADD consumer_category VARCHAR(32),
    ADD schedule_type VARCHAR(32),
    ADD sanctioned_load_kw DECIMAL(9,3),
    ADD phase_type VARCHAR(16),
    ADD billing_cycle_day TINYINT UNSIGNED,
    ADD tariff_profile VARCHAR(64),
    ADD CONSTRAINT positive_load CHECK (sanctioned_load_kw > 0),
    ADD CONSTRAINT cycle_day CHECK (billing_cycle_day BETWEEN 1 AND 31);

-- Keycloak subject identifiers are opaque and case-sensitive, including trailing spaces.
ALTER TABLE household_member MODIFY subject_id VARCHAR(255)
    CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL;
