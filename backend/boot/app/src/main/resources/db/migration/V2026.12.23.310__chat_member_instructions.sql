-- What a member asked the chat to keep in mind when it answers them; no row means nothing was written.
-- The member id carries no foreign key, as in chat_conversation.
-- Rolling back means a forward migration dropping the table; only these texts are lost.
CREATE TABLE chat_member_instructions (
    owner_id    uuid          PRIMARY KEY,
    body        varchar(1500) NOT NULL CHECK (body <> ''),
    updated_at  timestamptz   NOT NULL DEFAULT now()
);
