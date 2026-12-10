CREATE TABLE IF NOT EXISTS greenhouse_work_feedback (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    author_id BIGINT NOT NULL,
    title VARCHAR(100) NOT NULL,
    body TEXT NOT NULL,
    status ENUM('pending','replied','withdrawn') NOT NULL DEFAULT 'pending',
    reply_text TEXT,
    handler_id BIGINT,
    replied_at DATETIME,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    version BIGINT NOT NULL DEFAULT 0,
    FOREIGN KEY (author_id) REFERENCES todo_login_user(id),
    FOREIGN KEY (handler_id) REFERENCES todo_login_user(id),
    INDEX (author_id,status,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT IGNORE INTO menu_tree(item_id,parent_id,module_id,item_name,item_url)
VALUES (104,100,'todo','建议反馈','/maintain/todo/feedback.jsp');
INSERT IGNORE INTO menu_view(role_id,item_id)
SELECT r.role_id,m.item_id FROM (SELECT 1 role_id UNION ALL SELECT 2 UNION ALL SELECT 3) r
JOIN menu_tree m ON m.item_id=104 AND m.item_url='/maintain/todo/feedback.jsp';
