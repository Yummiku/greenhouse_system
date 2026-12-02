-- Optional menu entry. Select the intended database before running this script.
-- No schema changes, sample writes or removal of existing menus.
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;
START TRANSACTION;
SET @twin_root=(SELECT MIN(item_id) FROM menu_tree WHERE module_id='dashboard' AND parent_id=0);
SET @twin_next=(SELECT COALESCE(MAX(item_id),0)+1 FROM menu_tree);
INSERT INTO menu_tree(item_id,parent_id,module_id,item_name,item_url)
SELECT @twin_next,0,'dashboard','驾驶舱','' WHERE @twin_root IS NULL;
SET @twin_root=(SELECT MIN(item_id) FROM menu_tree WHERE module_id='dashboard' AND parent_id=0);
SET @twin_next=(SELECT COALESCE(MAX(item_id),0)+1 FROM menu_tree);
INSERT INTO menu_tree(item_id,parent_id,module_id,item_name,item_url)
SELECT @twin_next,@twin_root,'dashboard','数字孪生园区','/maintain/twin/index.jsp'
WHERE NOT EXISTS(SELECT 1 FROM menu_tree WHERE item_url='/maintain/twin/index.jsp');
INSERT IGNORE INTO menu_view(role_id,item_id)
SELECT r.role_id,m.item_id FROM (SELECT 1 AS role_id UNION ALL SELECT 2 UNION ALL SELECT 3) r
JOIN menu_tree m ON m.item_id=@twin_root OR m.item_url='/maintain/twin/index.jsp';
COMMIT;
