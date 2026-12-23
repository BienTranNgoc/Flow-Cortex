-- The key an admin needs to read a member's chat conversation. No role is granted it here: ADMIN holds every key
-- through its super_admin flag, any other role gets it only when an admin adds it. Reading also needs the server
-- switch flowcortex.chat.admin-log.enabled, which is off by default.
--
-- Rollback (revert the code too):
--   DELETE FROM role_permission WHERE permission_key = 'chat.conversation.view';
--   DELETE FROM permission WHERE key = 'chat.conversation.view';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.330';
INSERT INTO permission (key, module, feature, action, super_admin_only, sort_order)
SELECT 'chat.conversation.view', 'chat', 'conversation', 'view', false, COALESCE(MAX(sort_order), 0) + 1
FROM permission;
