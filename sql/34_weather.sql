-- 第15周（唐昕煜）天气管理模块：地区配置、原始观测、人工测试记录
-- 目标库：greenhouse_system。可重复执行，不含 DROP / USE / 数据回填。

CREATE TABLE IF NOT EXISTS weather_region (
    id BIGINT NOT NULL AUTO_INCREMENT,
    region_code VARCHAR(32) NOT NULL,
    region_name VARCHAR(100) NOT NULL,
    latitude DECIMAL(9,6) NULL,
    longitude DECIMAL(9,6) NULL,
    enabled TINYINT NOT NULL DEFAULT 1,
    created_by BIGINT NULL,
    updated_by BIGINT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_weather_region_code (region_code),
    CONSTRAINT chk_weather_region_enabled CHECK (enabled IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 原始观测：一次获取写入一行，失败也留记录（fetch_status=failed + error_message），便于核对
CREATE TABLE IF NOT EXISTS weather_observation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    region_id BIGINT NOT NULL,
    observed_at DATETIME NOT NULL,
    temperature DECIMAL(6,2) NULL,
    humidity DECIMAL(6,2) NULL,
    weather_text VARCHAR(32) NULL,
    wind VARCHAR(32) NULL,
    source VARCHAR(16) NOT NULL DEFAULT 'simulated',
    fetch_status VARCHAR(16) NOT NULL DEFAULT 'ok',
    error_message VARCHAR(255) NULL,
    fetched_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_weather_obs (region_id, observed_at),
    KEY idx_weather_obs_time (observed_at),
    CONSTRAINT chk_weather_obs_source CHECK (source IN ('api','simulated')),
    CONSTRAINT chk_weather_obs_status CHECK (fetch_status IN ('ok','failed','simulated'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 人工测试记录：人工录入的测试值单独存，不改原始观测
CREATE TABLE IF NOT EXISTS weather_manual_test (
    id BIGINT NOT NULL AUTO_INCREMENT,
    region_id BIGINT NOT NULL,
    tested_at DATETIME NOT NULL,
    temperature DECIMAL(6,2) NULL,
    humidity DECIMAL(6,2) NULL,
    weather_text VARCHAR(32) NULL,
    note VARCHAR(255) NULL,
    created_by BIGINT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_weather_test_time (tested_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO weather_region (region_code, region_name, latitude, longitude, enabled, created_by, updated_by)
SELECT 'GUZHEN', '安徽省蚌埠市固镇县', 33.316700, 117.316700, 1, NULL, NULL
WHERE NOT EXISTS (SELECT 1 FROM weather_region WHERE region_code = 'GUZHEN');
