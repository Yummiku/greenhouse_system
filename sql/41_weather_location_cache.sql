-- 第16周：按访问者位置查询天气的缓存（按地区/坐标粗粒度缓存，15 分钟）
-- 目标库：greenhouse_system。可重复执行。

CREATE TABLE IF NOT EXISTS weather_location_cache (
    cache_key VARCHAR(64) NOT NULL,
    region_name VARCHAR(100) NULL,
    temperature DECIMAL(6,2) NULL,
    humidity DECIMAL(6,2) NULL,
    weather_text VARCHAR(32) NULL,
    wind VARCHAR(32) NULL,
    observed_at DATETIME NULL,
    fetched_at DATETIME NOT NULL,
    last_success_at DATETIME NULL,
    last_error VARCHAR(255) NULL,
    error_at DATETIME NULL,
    source VARCHAR(16) NOT NULL DEFAULT 'api',
    manual TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (cache_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
