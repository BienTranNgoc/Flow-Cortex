-- Seed the system workflow every composed video is a run of. It is private and owned by nobody who can sign in, so no
-- member list, count or by-id read finds it, and it has no steps: the code that starts a run compiles them.
--
-- Rollback (valid only while no run points at the workflow):
--   BEGIN;
--   DELETE FROM workflow WHERE id = '7c3d1f9e-5b2a-4e8c-9a41-6d0f2b8e3001';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.24.120';
--   COMMIT;

INSERT INTO workflow (id, owner_id, name, is_shared, visibility, status, created_at, updated_at)
VALUES (
    '7c3d1f9e-5b2a-4e8c-9a41-6d0f2b8e3001',
    '00000000-0000-0000-0000-000000000000',
    'Video theo kịch bản',
    false,
    'private',
    'published',
    clock_timestamp(),
    clock_timestamp()
) ON CONFLICT (id) DO NOTHING;
