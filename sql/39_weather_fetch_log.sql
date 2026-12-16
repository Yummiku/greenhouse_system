-- 天气取数失败日志：成功观测保留在 weather_observation，失败单独记在这里
-- 目标库：greenhouse_system。可重复执行。

CREATE TABLE IF NOT EXISTS weather_fetch_log (
    id BIGINT NOT NULL AUTO_INCREMENT,
    region_id BIGINT NOT NULL,
    observed_at DATETIME NOT NULL,
    status VARCHAR(16) NOT NULL,
    error_message VARCHAR(255) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_weather_log_time (region_id, created_at),
    CONSTRAINT chk_weather_log_status CHECK (status IN ('ok','failed'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
