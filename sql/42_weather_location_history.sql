-- 第16周：按访问者位置查询天气的历史（按地区/坐标粗粒度缓存，15 分钟刷新）
-- 目标库：greenhouse_system。可重复执行。

CREATE TABLE IF NOT EXISTS weather_location_history (
    id BIGINT NOT NULL AUTO_INCREMENT,
    cache_key VARCHAR(64) NOT NULL,
    region_name VARCHAR(100) NULL,
    observed_at DATETIME NOT NULL,
    temperature DECIMAL(6,2) NULL,
    humidity DECIMAL(6,2) NULL,
    weather_text VARCHAR(32) NULL,
    wind VARCHAR(32) NULL,
    fetched_at DATETIME NOT NULL,
    source VARCHAR(16) NOT NULL DEFAULT 'api',
    PRIMARY KEY (id),
    UNIQUE KEY uq_location_history (cache_key, observed_at),
    KEY idx_location_history_time (cache_key, observed_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
