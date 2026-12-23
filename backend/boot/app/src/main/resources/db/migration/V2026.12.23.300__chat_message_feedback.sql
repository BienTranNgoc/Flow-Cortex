-- A member's thumbs up or down on an assistant answer, with an optional reason: one row per member and message.
-- The member id carries no foreign key, as in chat_conversation; the row goes with its message.
-- Rolling back means a forward migration dropping the table; only the ratings are lost.
CREATE TABLE chat_message_feedback (
    message_id  uuid         NOT NULL REFERENCES chat_message (id) ON DELETE CASCADE,
    member_id   uuid         NOT NULL,
    verdict     varchar(8)   NOT NULL CHECK (verdict IN ('up', 'down')),
    reason      varchar(500),
    created_at  timestamptz  NOT NULL DEFAULT now(),
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    PRIMARY KEY (message_id, member_id)
);
