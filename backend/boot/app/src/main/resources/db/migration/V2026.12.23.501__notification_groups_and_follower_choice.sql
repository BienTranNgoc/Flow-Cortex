-- A grouped notification is replaced in place by a larger one with the same id; a single one keeps size 1.
ALTER TABLE notification ADD COLUMN group_size int NOT NULL DEFAULT 1;

-- The member's choice for "followed you" notifications; on until changed, like in_app.
ALTER TABLE notification_preference ADD COLUMN new_follower boolean NOT NULL DEFAULT true;
