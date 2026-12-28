-- V7__sleep_sessions.sql
-- One row per sleep, including naps. Minutes are nullable: a number Google did not report is
-- missing, not zero.

CREATE TABLE IF NOT EXISTS sleep_sessions (
    id              UUID          PRIMARY KEY DEFAULT uuid_generate_v4(),
    user_id         UUID          NOT NULL REFERENCES users(id),
    external_id     VARCHAR(255)  NOT NULL,
    started_at      TIMESTAMP     NOT NULL,
    ended_at        TIMESTAMP     NOT NULL,
    wake_date       DATE          NOT NULL,
    minutes_asleep  INTEGER,
    minutes_awake   INTEGER,
    minutes_light   INTEGER,
    minutes_deep    INTEGER,
    minutes_rem     INTEGER,
    main_sleep      BOOLEAN       NOT NULL,
    CONSTRAINT uk_sleep_sessions_user_external_id UNIQUE (user_id, external_id)
);

CREATE INDEX IF NOT EXISTS idx_sleep_sessions_user_wake_date
    ON sleep_sessions (user_id, wake_date);
