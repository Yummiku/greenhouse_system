-- MySQL 8 incremental migration; execute in the selected deployment database.
-- Requires 09 / 11 / 14 / 16 / 18. Does not dispatch to physical equipment.
CREATE TABLE IF NOT EXISTS control_command (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 greenhouse_id BIGINT NOT NULL, greenhouse_code VARCHAR(64) NOT NULL, greenhouse_name VARCHAR(100) NOT NULL,
 device_pk INT UNSIGNED NOT NULL, device_code VARCHAR(255) NOT NULL, device_name VARCHAR(255) NOT NULL,
 control_purpose VARCHAR(32) NOT NULL, binding_time DATETIME NULL,
 command_action ENUM('on','off') NOT NULL, source ENUM('manual') NOT NULL DEFAULT 'manual',
 execution_mode ENUM('simulated') NOT NULL DEFAULT 'simulated',
 state ENUM('pending','dispatched','success','failed','timeout','cancelled') NOT NULL DEFAULT 'pending',
 operator_id BIGINT NOT NULL, operator_name VARCHAR(100) NOT NULL,
 request_key VARCHAR(64) NOT NULL, request_fingerprint CHAR(64) NOT NULL,
 note VARCHAR(1000) NOT NULL DEFAULT '', timeout_seconds INT NOT NULL,
 dispatched_by BIGINT NULL, dispatched_name VARCHAR(100) NULL, dispatched_at DATETIME NULL,
 deadline_at DATETIME NULL, completed_at DATETIME NULL, receipt_key VARCHAR(64) NULL,
 receipt_result VARCHAR(16) NULL, receipt_note VARCHAR(1000) NULL,
 version INT NOT NULL DEFAULT 1, created_at DATETIME NOT NULL, updated_at DATETIME NOT NULL,
 active_slot TINYINT GENERATED ALWAYS AS (CASE WHEN state IN ('pending','dispatched') THEN 1 ELSE NULL END) STORED,
 UNIQUE KEY uq_control_request(operator_id,request_key), UNIQUE KEY uq_control_device(device_pk,active_slot),
 INDEX ix_control_scope(greenhouse_id,created_at,id), INDEX ix_control_due(state,deadline_at),
 CONSTRAINT ck_control_timeout CHECK(timeout_seconds BETWEEN 5 AND 3600)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS control_command_history (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, command_id BIGINT NOT NULL,
 action VARCHAR(32) NOT NULL, actor_id BIGINT NULL, actor_name VARCHAR(100) NOT NULL,
 from_state VARCHAR(16) NULL, to_state VARCHAR(16) NOT NULL, note VARCHAR(1000) NOT NULL,
 created_at DATETIME NOT NULL, INDEX ix_control_history(command_id,id),
 CONSTRAINT fk_control_history FOREIGN KEY(command_id) REFERENCES control_command(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
