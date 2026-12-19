CREATE TABLE rooms (
    id uuid PRIMARY KEY,
    name varchar(32) NOT NULL UNIQUE,
    description text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT current_timestamp
);

INSERT INTO rooms (id, name, description)
VALUES
    ('10000000-0000-4000-8000-000000000001', 'general', 'General conversation'),
    ('10000000-0000-4000-8000-000000000002', 'random', 'Off-topic conversation'),
    ('10000000-0000-4000-8000-000000000003', 'tech', 'Technology and programming'),
    ('10000000-0000-4000-8000-000000000004', 'music', 'Music and listening');

CREATE TABLE messages (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sender_id uuid NOT NULL REFERENCES users (id),
    room_id uuid NOT NULL REFERENCES rooms (id),
    client_message_id uuid NOT NULL,
    content text NOT NULL CHECK (char_length(content) BETWEEN 1 AND 1000),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (sender_id, client_message_id)
);

CREATE INDEX messages_room_history_idx ON messages (room_id, id DESC);
