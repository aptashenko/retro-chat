CREATE TABLE conversations (
    id uuid PRIMARY KEY,
    created_at timestamptz NOT NULL DEFAULT current_timestamp,
    participant_low_id uuid NOT NULL REFERENCES users (id),
    participant_high_id uuid NOT NULL REFERENCES users (id),
    CONSTRAINT conversations_ordered_pair CHECK (participant_low_id < participant_high_id),
    CONSTRAINT conversations_unique_pair UNIQUE (participant_low_id, participant_high_id)
);

CREATE TABLE conversation_members (
    conversation_id uuid NOT NULL REFERENCES conversations (id),
    user_id uuid NOT NULL REFERENCES users (id),
    last_read_message_id bigint,
    PRIMARY KEY (conversation_id, user_id)
);

CREATE INDEX conversation_members_by_user_idx ON conversation_members (user_id, conversation_id);

ALTER TABLE messages
    ADD COLUMN conversation_id uuid REFERENCES conversations (id),
    ALTER COLUMN room_id DROP NOT NULL,
    ADD CONSTRAINT messages_single_destination
        CHECK ((room_id IS NOT NULL) <> (conversation_id IS NOT NULL)),
    ADD CONSTRAINT messages_conversation_sender_fk
        FOREIGN KEY (conversation_id, sender_id)
        REFERENCES conversation_members (conversation_id, user_id),
    ADD CONSTRAINT messages_conversation_message_key UNIQUE (conversation_id, id);

CREATE INDEX messages_conversation_unread_idx
    ON messages (conversation_id, sender_id, id) WHERE conversation_id IS NOT NULL;

ALTER TABLE conversation_members
    ADD CONSTRAINT conversation_members_read_message_fk
        FOREIGN KEY (conversation_id, last_read_message_id)
        REFERENCES messages (conversation_id, id);
