-- V8__dismissed_imports.sql
-- Source records whose synced activity the user deleted, so a later sync does not import them
-- again.

CREATE TABLE IF NOT EXISTS dismissed_imports (
    id            UUID          PRIMARY KEY DEFAULT uuid_generate_v4(),
    user_id       UUID          NOT NULL REFERENCES users(id),
    external_id   VARCHAR(255)  NOT NULL,
    dismissed_at  TIMESTAMP     NOT NULL,
    CONSTRAINT uk_dismissed_imports_user_external_id UNIQUE (user_id, external_id)
);
