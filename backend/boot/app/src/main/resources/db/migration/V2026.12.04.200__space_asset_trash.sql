-- The Trash state of a library asset, written by the asset module's delete routes and cleared by its Trash
-- provider. Expand-only: both columns are nullable, every existing row stays live, and the registry's inserts are
-- unaffected. Rollback after removing the routes: drop the check and both columns.
ALTER TABLE space_asset
    ADD COLUMN deleted_at timestamptz,
    ADD COLUMN deleted_by uuid,
    ADD CONSTRAINT ck_space_asset_trash CHECK ((deleted_at IS NULL) = (deleted_by IS NULL));
