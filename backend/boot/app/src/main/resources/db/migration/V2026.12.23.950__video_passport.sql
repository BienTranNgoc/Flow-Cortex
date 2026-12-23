-- The public record of how a dubbed video was made: at most one per run, opened by its code.
-- snapshot holds everything the public page shows, so an old passport never changes with the code
-- that made it. sha256 and bytes describe the exported file. The lines go with their run.
CREATE TABLE video_passport (
    id          uuid         PRIMARY KEY,
    run_id      uuid         NOT NULL UNIQUE REFERENCES workflow_run (id) ON DELETE CASCADE,
    code        varchar(22)  NOT NULL UNIQUE,
    snapshot    jsonb        NOT NULL,
    sha256      varchar(64)  NOT NULL,
    bytes       bigint       NOT NULL,
    show_lines  boolean      NOT NULL,
    enabled     boolean      NOT NULL,
    created_at  timestamptz  NOT NULL
);
