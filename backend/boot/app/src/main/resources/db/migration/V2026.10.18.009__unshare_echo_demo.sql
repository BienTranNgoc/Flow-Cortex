-- The URL echo demo seeded by V2026.10.02.002 is no longer listed for members, so nobody looking
-- for the dub workflow lands in it. Its existing runs stay readable: run reads are owner-scoped.
UPDATE workflow SET is_shared = false WHERE id = 'f2c8d6ef-9d9c-4c8a-91b3-7c6a7d2fb101';
