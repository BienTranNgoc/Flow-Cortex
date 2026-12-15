-- The on/off switch of a capability: off takes every save and start of a step of that type out of service.
-- Every existing row stays on. Additive only; a constant default rewrites no row on PostgreSQL 11+.
--
-- Rollback (revert the code first):
--   ALTER TABLE capability_catalog DROP COLUMN enabled;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.06.600';

ALTER TABLE capability_catalog ADD COLUMN enabled boolean NOT NULL DEFAULT true;
