-- Reports of posts and replies in the community feed. Additive.
-- A report goes with its content and with its reporter's account; closed_by only empties when a staff account goes.
CREATE TABLE community_report (
    id           uuid           PRIMARY KEY,
    post_id      uuid           REFERENCES community_post (id) ON DELETE CASCADE,
    reply_id     uuid           REFERENCES community_reply (id) ON DELETE CASCADE,
    reporter_id  uuid           NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    reason       varchar(20)    NOT NULL,
    details      varchar(1000),
    status       varchar(16)    NOT NULL DEFAULT 'open',
    created_at   timestamptz    NOT NULL,
    closed_by    uuid           REFERENCES app_user (id) ON DELETE SET NULL,
    closed_at    timestamptz,
    CONSTRAINT ck_community_report_content CHECK (num_nonnulls(post_id, reply_id) = 1),
    CONSTRAINT ck_community_report_reason CHECK (reason IN ('spam', 'harmful', 'scam', 'inappropriate', 'other')),
    CONSTRAINT ck_community_report_status CHECK (status IN ('open', 'dismissed', 'hidden')),
    CONSTRAINT ck_community_report_closed CHECK ((status = 'open') = (closed_at IS NULL)),
    CONSTRAINT uq_community_report_post UNIQUE (post_id, reporter_id),
    CONSTRAINT uq_community_report_reply UNIQUE (reply_id, reporter_id)
);

CREATE INDEX community_report_open_idx ON community_report (created_at DESC) WHERE status = 'open';
CREATE INDEX community_report_reporter_idx ON community_report (reporter_id);
CREATE INDEX community_report_closed_by_idx ON community_report (closed_by) WHERE closed_by IS NOT NULL;
