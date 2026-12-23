-- The member's choices for "replied to your post" and "liked your post"; on until changed, like new_follower.
ALTER TABLE notification_preference ADD COLUMN post_reply boolean NOT NULL DEFAULT true;
ALTER TABLE notification_preference ADD COLUMN post_like boolean NOT NULL DEFAULT true;
