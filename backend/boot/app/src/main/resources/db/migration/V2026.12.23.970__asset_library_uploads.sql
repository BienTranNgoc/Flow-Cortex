-- Files a member uploads straight into the asset library: a 'library' source, which belongs to no run, and a
-- 'document' kind. Expand-only for the running version, which never writes the new values: a dropped NOT NULL,
-- two replaced CHECKs (PostgreSQL named the inline ones <table>_<column>_check) and one partial index for the
-- upload-storage sum. Short lock, no row rewrite. media_asset_id stays NOT NULL: a direct upload has one, its
-- upload id, and the unique key makes a repeated save idempotent.

ALTER TABLE space_asset
    ALTER COLUMN run_id DROP NOT NULL,
    DROP CONSTRAINT space_asset_source_check,
    DROP CONSTRAINT space_asset_kind_check,
    ADD CONSTRAINT ck_space_asset_source CHECK (source IN ('run', 'upload', 'library')),
    ADD CONSTRAINT ck_space_asset_kind CHECK (kind IN ('video', 'image', 'audio', 'document')),
    ADD CONSTRAINT ck_space_asset_run CHECK ((source = 'library') = (run_id IS NULL));

CREATE INDEX idx_space_asset_library ON space_asset (space_id) WHERE source = 'library';
