update notification
set target_path = '/study?manage=' || resource_id
where type = 'study.application.requested'
  and target_path = '/study'
  and resource_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$';
