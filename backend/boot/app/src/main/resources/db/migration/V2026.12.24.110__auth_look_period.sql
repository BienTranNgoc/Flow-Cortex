-- Periods during which the public sign-in pages wear a seasonal look, each a half-open range
-- [starts_at, ends_at). No row covering an instant means the default look, so 'default' is never stored.
-- The exclusion constraint is the last guard against two periods overlapping; a range column type needs no
-- extension for GiST. The actor columns carry no foreign key, as in app_setting_change.
--
-- Rollback: drop table auth_look_period (its history rows in app_setting_change, key 'auth.look.schedule',
-- may stay).
CREATE TABLE auth_look_period (
    id         UUID        PRIMARY KEY,
    look       TEXT        NOT NULL,
    starts_at  TIMESTAMPTZ NOT NULL,
    ends_at    TIMESTAMPTZ NOT NULL,
    version    INTEGER     NOT NULL,
    created_by UUID,
    created_at TIMESTAMPTZ NOT NULL,
    updated_by UUID,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT auth_look_period_look_check CHECK (look IN ('christmas', 'tet')),
    CONSTRAINT auth_look_period_range_check CHECK (ends_at > starts_at),
    CONSTRAINT auth_look_period_no_overlap EXCLUDE USING gist (tstzrange(starts_at, ends_at) WITH &&)
);
