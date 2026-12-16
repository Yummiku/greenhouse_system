-- 第16周低温模拟处置。先执行21、31、33、37；不写入测试数据。
-- 既有人工指令保持不变；自动来源只由服务端生成。
ALTER TABLE control_command MODIFY source ENUM('manual','automatic') NOT NULL DEFAULT 'manual';
CREATE TABLE IF NOT EXISTS alarm_heating_config (
 rule_id BIGINT PRIMARY KEY, device_pk INT UNSIGNED NOT NULL,
 disposition_mode ENUM('automatic','manual') NOT NULL,
 release_mode ENUM('automatic','review') NOT NULL,
 timeout_seconds INT NOT NULL DEFAULT 60, enabled TINYINT NOT NULL DEFAULT 1,
 updated_by BIGINT NOT NULL, updated_name VARCHAR(100) NOT NULL, updated_at DATETIME NOT NULL,
 CONSTRAINT ck_heating_timeout CHECK(timeout_seconds BETWEEN 5 AND 3600),
 CONSTRAINT fk_heating_rule FOREIGN KEY(rule_id) REFERENCES threshold_rule(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS alarm_heating_cycle (
 event_id BIGINT PRIMARY KEY, rule_id BIGINT NOT NULL, device_pk INT UNSIGNED NOT NULL,
 binding_time DATETIME NULL, device_code VARCHAR(255) NOT NULL, device_name VARCHAR(255) NOT NULL,
 disposition_mode VARCHAR(16) NOT NULL, release_mode VARCHAR(16) NOT NULL,
 timeout_seconds INT NOT NULL, configured_by BIGINT NOT NULL, configured_name VARCHAR(100) NOT NULL,
 state VARCHAR(32) NOT NULL DEFAULT 'awaiting_start', trouble VARCHAR(1000) NOT NULL DEFAULT '',
 start_command_id BIGINT NULL, stop_command_id BIGINT NULL,
 recovery_sample_id BIGINT NULL, recovery_value DECIMAL(18,6) NULL, recovery_time DATETIME NULL,
 recovery_rule_id BIGINT NULL, recovery_lower DECIMAL(18,6) NULL, recovery_upper DECIMAL(18,6) NULL,
 reviewed_by BIGINT NULL, reviewed_name VARCHAR(100) NULL, reviewed_at DATETIME NULL,
 created_at DATETIME NOT NULL, updated_at DATETIME NOT NULL,
 CONSTRAINT fk_heating_event FOREIGN KEY(event_id) REFERENCES alarm_event(id),
 INDEX ix_heating_state(state,event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS alarm_heating_command (
 command_id BIGINT PRIMARY KEY, event_id BIGINT NOT NULL,
 phase ENUM('start','stop') NOT NULL, sample_id BIGINT NOT NULL,
 UNIQUE KEY uq_heating_phase(event_id,phase),
 CONSTRAINT fk_heating_command FOREIGN KEY(command_id) REFERENCES control_command(id),
 CONSTRAINT fk_heating_command_event FOREIGN KEY(event_id) REFERENCES alarm_heating_cycle(event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
