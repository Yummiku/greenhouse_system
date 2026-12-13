SET @weather_parent=(SELECT item_id FROM menu_tree WHERE item_id=200 LIMIT 1);
SET @weather_item=COALESCE((SELECT item_id FROM menu_tree WHERE item_url='/maintain/weather/weather.jsp' LIMIT 1),(SELECT COALESCE(MAX(item_id),0)+1 FROM menu_tree));
INSERT INTO menu_tree(item_id,parent_id,module_id,item_name,item_url)
SELECT @weather_item,@weather_parent,'weather','天气管理','/maintain/weather/weather.jsp'
WHERE @weather_parent IS NOT NULL AND NOT EXISTS(SELECT 1 FROM menu_tree WHERE item_url='/maintain/weather/weather.jsp');
INSERT IGNORE INTO menu_view(role_id,item_id)
SELECT r.role_id,@weather_item FROM (SELECT 1 role_id UNION ALL SELECT 2 UNION ALL SELECT 3) r
WHERE EXISTS(SELECT 1 FROM menu_tree WHERE item_id=@weather_item AND item_url='/maintain/weather/weather.jsp');

SET @collector_parent=(SELECT item_id FROM menu_tree WHERE item_id=200 LIMIT 1);
SET @collector_item=COALESCE((SELECT item_id FROM menu_tree WHERE item_url='/maintain/collector/task.jsp' LIMIT 1),(SELECT COALESCE(MAX(item_id),0)+1 FROM menu_tree));
INSERT INTO menu_tree(item_id,parent_id,module_id,item_name,item_url)
SELECT @collector_item,@collector_parent,'collector','采集任务','/maintain/collector/task.jsp'
WHERE @collector_parent IS NOT NULL AND NOT EXISTS(SELECT 1 FROM menu_tree WHERE item_url='/maintain/collector/task.jsp');
INSERT IGNORE INTO menu_view(role_id,item_id)
SELECT r.role_id,@collector_item FROM (SELECT 1 role_id UNION ALL SELECT 2 UNION ALL SELECT 3) r
WHERE EXISTS(SELECT 1 FROM menu_tree WHERE item_id=@collector_item AND item_url='/maintain/collector/task.jsp');
