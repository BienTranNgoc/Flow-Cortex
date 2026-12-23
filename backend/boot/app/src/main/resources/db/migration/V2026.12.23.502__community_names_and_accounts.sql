-- The one rule for the name other people read. A sign-in provider that sends no name leaves the local part of the email
-- as the account's name; that, or a name that is an email address, gives way to the username, for stored names too.
-- NULL when there is no username either: the application then shows a neutral word.
CREATE FUNCTION app_user_public_name(name text, username text, email text) RETURNS text
    LANGUAGE sql IMMUTABLE PARALLEL SAFE
AS $$
    SELECT CASE WHEN position('@' IN name) > 0 OR lower(name) = lower(split_part(email, '@', 1))
                THEN username ELSE name END
$$;

-- Otherwise the view is the one of V2026.12.23.500.
DROP VIEW community_member;

CREATE VIEW community_member AS
SELECT u.id                                            AS user_id,
       u.username,
       app_user_public_name(u.name, u.username, u.email) AS name,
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

-- Blocks keep the name of the moment they were made.
UPDATE community_block b
   SET name = app_user_public_name(b.name, b.username, u.email)
  FROM app_user u
 WHERE u.id = b.blocked_id;

-- Whoever ever had a page, shown or not. Only for a member's own actions, such as unfollowing, and for showing members
-- their own posts; whether anyone else sees the member is decided by community_member.
CREATE VIEW community_account AS
SELECT u.id AS user_id, u.username, app_user_public_name(u.name, u.username, u.email) AS name
  FROM community_profile c
  JOIN app_user u ON u.id = c.user_id
 WHERE u.username IS NOT NULL;
