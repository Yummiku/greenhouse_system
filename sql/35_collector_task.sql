-- 第15周（唐昕煜）采集任务管理：任务配置 + 运行记录
-- 目标库：greenhouse_system。可重复执行，不含 DROP / USE。

CREATE TABLE IF NOT EXISTS collector_task (
    id BIGINT NOT NULL AUTO_INCREMENT,
    task_name VARCHAR(100) NOT NULL,
    platform VARCHAR(32) NOT NULL DEFAULT 'testfood-guzhen',
    greenhouse_id BIGINT NOT NULL,
    device_pk INT UNSIGNED NOT NULL,
    metric_type VARCHAR(40) NOT NULL,
    interval_minutes INT NOT NULL DEFAULT 5,
    source VARCHAR(16) NOT NULL DEFAULT 'real',
    enabled TINYINT NOT NULL DEFAULT 1,
    created_by BIGINT NULL,
    updated_by BIGINT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_collector_task_target (platform, greenhouse_id, device_pk, metric_type),
    CONSTRAINT chk_collector_task_enabled CHECK (enabled IN (0,1)),
    CONSTRAINT chk_collector_task_interval CHECK (interval_minutes BETWEEN 1 AND 1440)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS collector_run (
    id BIGINT NOT NULL AUTO_INCREMENT,
    task_id BIGINT NOT NULL,
    started_at DATETIME NOT NULL,
    finished_at DATETIME NULL,
    status VARCHAR(20) NOT NULL,
    accepted INT NOT NULL DEFAULT 0,
    duplicated INT NOT NULL DEFAULT 0,
    rejected INT NOT NULL DEFAULT 0,
    message VARCHAR(255) NULL,
    PRIMARY KEY (id),
    KEY idx_collector_run_task (task_id, started_at),
    KEY idx_collector_run_time (started_at),
    CONSTRAINT chk_collector_run_status CHECK (status IN ('success','failed','skipped','session_expired'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO collector_task (task_name, platform, greenhouse_id, device_pk, metric_type, interval_minutes, source, enabled)
SELECT '固镇小气候-空气温度', 'testfood-guzhen', 1, 2, 'air_temperature', 2, 'real', 1
WHERE NOT EXISTS (SELECT 1 FROM collector_task WHERE platform='testfood-guzhen' AND greenhouse_id=1 AND device_pk=2 AND metric_type='air_temperature');
INSERT INTO collector_task (task_name, platform, greenhouse_id, device_pk, metric_type, interval_minutes, source, enabled)
SELECT '固镇小气候-空气湿度', 'testfood-guzhen', 1, 4, 'air_humidity', 2, 'real', 1
WHERE NOT EXISTS (SELECT 1 FROM collector_task WHERE platform='testfood-guzhen' AND greenhouse_id=1 AND device_pk=4 AND metric_type='air_humidity');
INSERT INTO collector_task (task_name, platform, greenhouse_id, device_pk, metric_type, interval_minutes, source, enabled)
SELECT '固镇小气候-光照强度', 'testfood-guzhen', 1, 10, 'illuminance', 2, 'real', 1
WHERE NOT EXISTS (SELECT 1 FROM collector_task WHERE platform='testfood-guzhen' AND greenhouse_id=1 AND device_pk=10 AND metric_type='illuminance');
