-- ============================================================
-- 64_tech_style_menu.sql  蓝色展示规范入口（肖泽亮 第14周）
-- 只补一个菜单项，不改动既有菜单；可重复执行
-- 公共菜单最终由戴锦晨统一合入，本脚本是最小增量片段
--
-- 编号占用：603（600 段驾驶舱下，601/602 已在 63 脚本中占用）
-- 权限：三角色可见（样式规范页只展示示例，不含真实业务数据）
-- ============================================================
SET NAMES utf8mb4;
-- Execute in the explicitly selected target database; do not switch schemas here.

INSERT INTO menu_tree (item_id, parent_id, module_id, item_name, item_url) VALUES
(603, 600, 'dashboard', '展示规范', '/maintain/dashboard/style_guide.jsp')
ON DUPLICATE KEY UPDATE
    parent_id = VALUES(parent_id),
    module_id = VALUES(module_id),
    item_name = VALUES(item_name),
    item_url  = VALUES(item_url);

INSERT IGNORE INTO menu_view (role_id, item_id) VALUES
(1, 603), (2, 603), (3, 603);

-- 核对：展示规范入口的可见角色
SELECT v.role_id, m.item_id, m.item_name, m.item_url
FROM menu_tree m
JOIN menu_view v ON v.item_id = m.item_id
WHERE m.item_id = 603
ORDER BY v.role_id;
