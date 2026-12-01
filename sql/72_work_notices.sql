-- Run in the selected local greenhouse database after 71.
CREATE TABLE IF NOT EXISTS greenhouse_work_notice (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    title VARCHAR(100) NOT NULL,
    body TEXT NOT NULL,
    creator_id BIGINT NOT NULL,
    publisher_id BIGINT NULL,
    status ENUM('draft','published','withdrawn') NOT NULL DEFAULT 'draft',
    published_at DATETIME NULL,
    previous_published_at DATETIME NULL,
    publish_count INT NOT NULL DEFAULT 0,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted_at DATETIME NULL,
    version BIGINT NOT NULL DEFAULT 0,
    INDEX (status, deleted_at, published_at),
    FOREIGN KEY (creator_id) REFERENCES todo_login_user(id),
    FOREIGN KEY (publisher_id) REFERENCES todo_login_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

UPDATE menu_tree SET item_url='/maintain/todo/work-dashboard.jsp',item_name='待办与公告驾驶舱'
WHERE item_id=102 AND module_id='todo' AND item_url='/maintain/todo/todo_dashboard.jsp';
INSERT IGNORE INTO menu_tree(item_id,parent_id,module_id,item_name,item_url)
VALUES(103,100,'todo','通知公告','/maintain/todo/notices.jsp');
INSERT IGNORE INTO menu_view(role_id,item_id)
SELECT roles.role_id,m.item_id FROM (SELECT 1 role_id UNION ALL SELECT 2 UNION ALL SELECT 3) roles
JOIN menu_tree m ON m.item_id=103 AND m.module_id='todo' AND m.item_url='/maintain/todo/notices.jsp';

CREATE TABLE IF NOT EXISTS greenhouse_notice_event (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    notice_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    action ENUM('publish','withdraw') NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (notice_id) REFERENCES greenhouse_work_notice(id),
    FOREIGN KEY (actor_id) REFERENCES todo_login_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
