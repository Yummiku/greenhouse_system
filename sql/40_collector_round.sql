-- 第16周：采集轮次与补采进度（在 35/36 建表之后执行，可重复执行）
-- 目标库：greenhouse_system

-- 1) 一轮采集一条记录：计划任务每轮一条，页面“立即执行”由接口先插一条 requested 再触发
CREATE TABLE IF NOT EXISTS collector_run_group (
    id CHAR(36) NOT NULL,
    trigger_type VARCHAR(16) NOT NULL DEFAULT 'schedule',
    requested_by BIGINT NULL,
    requested_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at DATETIME NULL,
    finished_at DATETIME NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'requested',
    message VARCHAR(255) NULL,
    PRIMARY KEY (id),
    KEY idx_group_status (status, requested_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2) collector_run 带上轮次编号，页面按轮次查结果，不再拿上一轮的记录充数
SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'collector_run' AND COLUMN_NAME = 'run_group');
SET @s := IF(@c = 0, 'ALTER TABLE collector_run ADD COLUMN run_group CHAR(36) NULL, ADD KEY idx_run_group (run_group)', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 3) 水位表补两列：任务尝试时间、已成功采样时间；老数据用 last_run_at / last_sample_time 回填
SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'collector_watermark' AND COLUMN_NAME = 'last_attempt_at');
SET @s := IF(@c = 0, 'ALTER TABLE collector_watermark ADD COLUMN last_attempt_at DATETIME NULL, ADD COLUMN backfill_floor DATETIME NULL', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

UPDATE collector_watermark SET last_attempt_at = last_run_at WHERE last_attempt_at IS NULL AND last_run_at IS NOT NULL;
UPDATE collector_watermark SET backfill_floor = last_sample_time WHERE backfill_floor IS NULL AND last_sample_time IS NOT NULL;

-- 4) 补采区间：成功才推进，失败保留区间与原因，下一轮继续
CREATE TABLE IF NOT EXISTS collector_backfill_gap (
    id BIGINT NOT NULL AUTO_INCREMENT,
    platform VARCHAR(40) NOT NULL,
    greenhouse_id BIGINT NOT NULL,
    device_pk INT NOT NULL,
    metric_type VARCHAR(40) NOT NULL,
    gap_from DATETIME NOT NULL,
    gap_to DATETIME NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'pending',
    attempts INT NOT NULL DEFAULT 0,
    last_error VARCHAR(255) NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_gap (platform, device_pk, metric_type, gap_from, gap_to)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 5) 任务周期与计划任务一致（虚拟机原任务 2 分钟）
UPDATE collector_task SET interval_minutes = 2 WHERE platform = 'testfood-guzhen' AND interval_minutes = 5;
