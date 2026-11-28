-- 完成63_log_menu.sql后，在已选定的目标库执行。无USE，不清空或覆盖既有菜单。
-- 补齐大棚、环境驾驶舱入口；报警驾驶舱由integration/alarm/36_alarm_menu.sql提供。
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;
START TRANSACTION;
SET @dash_root=(SELECT MIN(item_id) FROM menu_tree WHERE module_id='dashboard' AND parent_id=0);
SET @dash_next=(SELECT COALESCE(MAX(item_id),0)+1 FROM menu_tree);
INSERT INTO menu_tree(item_id,parent_id,module_id,item_name,item_url)
SELECT @dash_next,0,'dashboard','驾驶舱','' WHERE @dash_root IS NULL;
SET @dash_root=(SELECT MIN(item_id) FROM menu_tree WHERE module_id='dashboard' AND parent_id=0);
SET @dash_next=(SELECT COALESCE(MAX(item_id),0)+1 FROM menu_tree);
INSERT INTO menu_tree(item_id,parent_id,module_id,item_name,item_url)
SELECT @dash_next,@dash_root,'dashboard','大棚驾驶舱','/maintain/greenhouse/dashboard.jsp'
WHERE NOT EXISTS(SELECT 1 FROM menu_tree WHERE item_url='/maintain/greenhouse/dashboard.jsp');
SET @dash_next=(SELECT COALESCE(MAX(item_id),0)+1 FROM menu_tree);
INSERT INTO menu_tree(item_id,parent_id,module_id,item_name,item_url)
SELECT @dash_next,@dash_root,'dashboard','环境驾驶舱','/maintain/dashboard/environment/dashboard.jsp'
WHERE NOT EXISTS(SELECT 1 FROM menu_tree WHERE item_url='/maintain/dashboard/environment/dashboard.jsp');
INSERT IGNORE INTO menu_view(role_id,item_id)
SELECT roles_to_grant.role_id,m.item_id FROM (SELECT 1 AS role_id UNION ALL SELECT 2 UNION ALL SELECT 3) roles_to_grant
JOIN menu_tree m ON m.item_id=@dash_root OR m.item_url IN('/maintain/greenhouse/dashboard.jsp','/maintain/dashboard/environment/dashboard.jsp');
COMMIT;
SELECT m.item_id,m.item_name,m.item_url,v.role_id FROM menu_tree m JOIN menu_view v ON v.item_id=m.item_id
WHERE m.item_url IN('/maintain/greenhouse/dashboard.jsp','/maintain/dashboard/environment/dashboard.jsp') ORDER BY v.role_id,m.item_id;
