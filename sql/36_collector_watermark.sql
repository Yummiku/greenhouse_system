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

-- 以每项任务当前大棚和设备的有效实采初始化，保留已有独立水位。
INSERT INTO collector_watermark (platform, device_pk, metric_type, last_sample_time, last_run_at)
SELECT t.platform, t.device_pk, t.metric_type, MAX(s.sample_time), MAX(s.sample_time)
FROM collector_task t
LEFT JOIN environment_sample s ON s.greenhouse_id=t.greenhouse_id
    AND s.device_pk=t.device_pk AND s.metric_type=t.metric_type
    AND s.source='real' AND s.is_deleted=0
GROUP BY t.platform, t.device_pk, t.metric_type
ON DUPLICATE KEY UPDATE last_sample_time=COALESCE(VALUES(last_sample_time),collector_watermark.last_sample_time);
