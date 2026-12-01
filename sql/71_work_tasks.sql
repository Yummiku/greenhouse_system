-- Run in the selected local greenhouse database after 09 and 11.
-- Legacy project_todo rows remain available through their existing interfaces.
CREATE TABLE IF NOT EXISTS greenhouse_work_task (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    title VARCHAR(100) NOT NULL,
    description VARCHAR(2000) NOT NULL,
    greenhouse_id BIGINT NULL,
    creator_id BIGINT NOT NULL,
    assignee_id BIGINT NOT NULL,
    due_at DATETIME NOT NULL,
    status ENUM('pending','in_progress','completed') NOT NULL DEFAULT 'pending',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at DATETIME NULL,
    completed_at DATETIME NULL,
    deleted_at DATETIME NULL,
    version BIGINT NOT NULL DEFAULT 0,
    INDEX (assignee_id, deleted_at, due_at),
    INDEX (creator_id, deleted_at, due_at),
    FOREIGN KEY (greenhouse_id) REFERENCES greenhouse_file(id),
    FOREIGN KEY (creator_id) REFERENCES todo_login_user(id),
    FOREIGN KEY (assignee_id) REFERENCES todo_login_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS greenhouse_work_progress (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    task_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    status ENUM('in_progress','completed') NOT NULL,
    note VARCHAR(1000) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY (task_id, status),
    FOREIGN KEY (task_id) REFERENCES greenhouse_work_task(id),
    FOREIGN KEY (actor_id) REFERENCES todo_login_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Switch the existing work menu only when it still points to the old page.
UPDATE menu_tree SET item_url='/maintain/todo/work.jsp'
WHERE item_id=101 AND module_id='todo' AND item_url='/maintain/todo/todo_crud.jsp';
