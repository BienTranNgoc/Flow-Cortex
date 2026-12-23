-- Community feed: posts with images, one level of replies, likes and saves. Additive.
-- Everything goes with its author's account and with its post (ON DELETE CASCADE).

-- workflow_id has no foreign key on purpose: a deleted workflow must still show as "unavailable" on the post.
CREATE TABLE community_post (
    id           uuid           PRIMARY KEY,
    author_id    uuid           NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    body         varchar(4000)  NOT NULL,
    workflow_id  uuid,
    status       varchar(16)    NOT NULL DEFAULT 'visible',
    created_at   timestamptz    NOT NULL,
    edited_at    timestamptz,
    CONSTRAINT ck_community_post_status CHECK (status IN ('visible', 'hidden'))
);

CREATE INDEX community_post_newest_idx ON community_post (created_at DESC, id DESC) WHERE status = 'visible';
CREATE INDEX community_post_author_idx ON community_post (author_id, created_at DESC, id DESC);

CREATE TABLE community_post_image (
    id          uuid          PRIMARY KEY,
    post_id     uuid          NOT NULL REFERENCES community_post (id) ON DELETE CASCADE,
    position    smallint      NOT NULL,
    object_key  varchar(200)  NOT NULL,
    mime_type   varchar(50)   NOT NULL,
    width       int           NOT NULL,
    height      int           NOT NULL,
    CONSTRAINT uq_community_post_image_position UNIQUE (post_id, position),
    CONSTRAINT ck_community_post_image_position CHECK (position BETWEEN 0 AND 3)
);

CREATE TABLE community_reply (
    id          uuid           PRIMARY KEY,
    post_id     uuid           NOT NULL REFERENCES community_post (id) ON DELETE CASCADE,
    author_id   uuid           NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    body        varchar(1000)  NOT NULL,
    status      varchar(16)    NOT NULL DEFAULT 'visible',
    created_at  timestamptz    NOT NULL,
    CONSTRAINT ck_community_reply_status CHECK (status IN ('visible', 'hidden'))
);

CREATE INDEX community_reply_post_idx ON community_reply (post_id, created_at, id);
CREATE INDEX community_reply_author_idx ON community_reply (author_id);

CREATE TABLE community_post_like (
    post_id     uuid         NOT NULL REFERENCES community_post (id) ON DELETE CASCADE,
    user_id     uuid         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    created_at  timestamptz  NOT NULL,
    PRIMARY KEY (post_id, user_id)
);

CREATE INDEX community_post_like_time_idx ON community_post_like (post_id, created_at);
CREATE INDEX community_post_like_user_idx ON community_post_like (user_id);

CREATE TABLE community_post_save (
    post_id     uuid         NOT NULL REFERENCES community_post (id) ON DELETE CASCADE,
    user_id     uuid         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    created_at  timestamptz  NOT NULL,
    PRIMARY KEY (post_id, user_id)
);

CREATE INDEX community_post_save_user_idx ON community_post_save (user_id, created_at DESC, post_id DESC);

-- The last day each like of a post was announced to its author: one row per pair, so it never grows with time.
CREATE TABLE community_like_notice (
    post_id   uuid  NOT NULL REFERENCES community_post (id) ON DELETE CASCADE,
    liker_id  uuid  NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    day       date  NOT NULL,
    PRIMARY KEY (post_id, liker_id)
);

CREATE INDEX community_like_notice_liker_idx ON community_like_notice (liker_id);
