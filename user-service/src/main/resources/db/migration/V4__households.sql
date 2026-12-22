CREATE TABLE household (
    id CHAR(36) CHARACTER SET ascii PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE household_member (
    household_id CHAR(36) CHARACTER SET ascii NOT NULL,
    subject_id VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    member_role ENUM('OWNER','ADMIN','MEMBER','VIEWER') NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    PRIMARY KEY (household_id, subject_id),
    INDEX by_subject (subject_id, active),
    FOREIGN KEY (household_id) REFERENCES household(id)
);
