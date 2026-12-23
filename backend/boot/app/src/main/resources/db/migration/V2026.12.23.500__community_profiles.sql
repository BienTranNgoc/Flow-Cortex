-- Community: public member profiles, follows and blocks. Additive: four new tables and one view.
-- Every table goes with the account (ON DELETE CASCADE), so removing an app_user row removes its community data.

-- No row, or enabled = false, means the profile is private.
CREATE TABLE community_profile (
    user_id           uuid          PRIMARY KEY REFERENCES app_user (id) ON DELETE CASCADE,
    enabled           boolean       NOT NULL DEFAULT false,
    open_to_visitors  boolean       NOT NULL DEFAULT false,
    bio               varchar(300)  NOT NULL DEFAULT '',
    updated_at        timestamptz   NOT NULL
);

CREATE TABLE community_follow (
    id           uuid         PRIMARY KEY,
    follower_id  uuid         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    member_id    uuid         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    created_at   timestamptz  NOT NULL,
    CONSTRAINT uq_community_follow_pair UNIQUE (follower_id, member_id),
    CONSTRAINT ck_community_follow_not_self CHECK (follower_id <> member_id)
);

CREATE INDEX community_follow_followers_idx ON community_follow (member_id, created_at DESC, id DESC);
CREATE INDEX community_follow_following_idx ON community_follow (follower_id, created_at DESC, id DESC);

-- username and name are kept as they were when the block was made: the list stays usable to the member
-- who blocked without following the other member's later changes.
CREATE TABLE community_block (
    id          uuid         PRIMARY KEY,
    blocker_id  uuid         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    blocked_id  uuid         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    username    varchar(20)  NOT NULL,
    name        text         NOT NULL,
    created_at  timestamptz  NOT NULL,
    CONSTRAINT uq_community_block_pair UNIQUE (blocker_id, blocked_id),
    CONSTRAINT ck_community_block_not_self CHECK (blocker_id <> blocked_id)
);

CREATE INDEX community_block_blocker_idx ON community_block (blocker_id, created_at DESC, id DESC);
CREATE INDEX community_block_blocked_idx ON community_block (blocked_id);

-- The last day each follower was announced to a member: one row per pair, so it never grows with time.
CREATE TABLE community_follow_notice (
    member_id    uuid  NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    follower_id  uuid  NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    day          date  NOT NULL,
    PRIMARY KEY (member_id, follower_id)
);

CREATE INDEX community_follow_notice_follower_idx ON community_follow_notice (follower_id);

-- The one statement of who has a profile at all: switched on, and an account that is active, confirmed
-- and not being deleted. It carries no email or phone. The three COALESCE defaults are the ones
-- PreferenceMerge.withDefaults applies.
CREATE VIEW community_member AS
SELECT u.id                                            AS user_id,
       u.username,
       u.name,
       u.created_at                                    AS joined_at,
       c.bio,
       c.open_to_visitors,
       COALESCE(p.privacy ->> 'profile', 'everyone')   AS profile_privacy,
       COALESCE(p.privacy ->> 'activity', 'followers') AS activity_privacy,
       COALESCE(p.privacy ->> 'stats', 'show')         AS stats_privacy
  FROM community_profile c
  JOIN app_user u ON u.id = c.user_id
  LEFT JOIN account_preference p ON p.user_id = u.id
 WHERE c.enabled
   AND u.username IS NOT NULL
   AND u.status = 'ACTIVE'
   AND u.email_confirmed_at IS NOT NULL
   AND u.admin_disabled_at IS NULL
   AND u.deletion_requested_at IS NULL;
