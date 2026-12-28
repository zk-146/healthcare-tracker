-- V6__daily_health_metrics.sql
-- One row of health numbers per user per day. Every number is nullable: a metric Google did not
-- report is missing, not zero.

CREATE TABLE IF NOT EXISTS daily_health_metrics (
    id                     UUID             PRIMARY KEY DEFAULT uuid_generate_v4(),
    user_id                UUID             NOT NULL REFERENCES users(id),
    metric_date            DATE             NOT NULL,
    steps                  INTEGER,
    distance_km            DOUBLE PRECISION,
    calories_kcal          DOUBLE PRECISION,
    resting_heart_rate     INTEGER,
    heart_rate_avg         DOUBLE PRECISION,
    heart_rate_min         DOUBLE PRECISION,
    heart_rate_max         DOUBLE PRECISION,
    hrv_ms                 DOUBLE PRECISION,
    oxygen_saturation_pct  DOUBLE PRECISION,
    respiratory_rate       DOUBLE PRECISION,
    sleep_temperature_c    DOUBLE PRECISION,
    vo2_max                DOUBLE PRECISION,
    CONSTRAINT uk_daily_health_metrics_user_date UNIQUE (user_id, metric_date)
);
