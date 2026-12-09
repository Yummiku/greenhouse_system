-- Optional minimal menu append for Dai. Apply to the explicitly selected database after 37.
-- Matches the existing framework menu schema; preserve existing IDs and role mappings.
SET @control_parent=(SELECT item_id FROM menu_tree WHERE item_id=200 LIMIT 1);
SET @control_item=COALESCE((SELECT item_id FROM menu_tree WHERE item_url='/maintain/control/index.jsp' LIMIT 1),(SELECT COALESCE(MAX(item_id),0)+1 FROM menu_tree));
INSERT INTO menu_tree(item_id,parent_id,module_id,item_name,item_url)
SELECT @control_item,@control_parent,'control','控制指令','/maintain/control/index.jsp'
WHERE @control_parent IS NOT NULL AND NOT EXISTS(SELECT 1 FROM menu_tree WHERE item_url='/maintain/control/index.jsp');
INSERT IGNORE INTO menu_view(role_id,item_id)
SELECT r.role_id,@control_item FROM (SELECT 1 role_id UNION ALL SELECT 2 UNION ALL SELECT 3) r
WHERE EXISTS(SELECT 1 FROM menu_tree WHERE item_id=@control_item AND item_url='/maintain/control/index.jsp');
