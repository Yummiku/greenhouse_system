-- 第15周（唐昕煜）采集水位表：按平台 + 设备 + 指标记录补采进度
-- 目标库：greenhouse_system。可重复执行，不含 DROP / USE。
-- 用途：跨日补采时以水位为起点，不依赖采样表当前最大值；
--       即使采样表被清理过，也能知道该指标已经补到哪一刻。

CREATE TABLE IF NOT EXISTS collector_watermark (
    platform VARCHAR(32) NOT NULL,
    device_pk INT UNSIGNED NOT NULL,
    metric_type VARCHAR(40) NOT NULL,
    last_sample_time DATETIME NULL,
    last_run_at DATETIME NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (platform, device_pk, metric_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 用现有真实采样初始化水位，避免第一次补采从当天 0 点重新拉一遍
INSERT INTO collector_watermark (platform, device_pk, metric_type, last_sample_time, last_run_at)
SELECT 'testfood-guzhen', 2, 'air_temperature', MAX(sample_time), NOW()
FROM environment_sample WHERE source='real' AND metric_type='air_temperature'
ON DUPLICATE KEY UPDATE last_sample_time = GREATEST(COALESCE(last_sample_time, VALUES(last_sample_time)), VALUES(last_sample_time));

INSERT INTO collector_watermark (platform, device_pk, metric_type, last_sample_time, last_run_at)
SELECT 'testfood-guzhen', 4, 'air_humidity', MAX(sample_time), NOW()
FROM environment_sample WHERE source='real' AND metric_type='air_humidity'
ON DUPLICATE KEY UPDATE last_sample_time = GREATEST(COALESCE(last_sample_time, VALUES(last_sample_time)), VALUES(last_sample_time));

INSERT INTO collector_watermark (platform, device_pk, metric_type, last_sample_time, last_run_at)
SELECT 'testfood-guzhen', 10, 'illuminance', MAX(sample_time), NOW()
FROM environment_sample WHERE source='real' AND metric_type='illuminance'
ON DUPLICATE KEY UPDATE last_sample_time = GREATEST(COALESCE(last_sample_time, VALUES(last_sample_time)), VALUES(last_sample_time));
