ALTER TABLE rooms ADD COLUMN archived_at timestamptz;

UPDATE rooms
SET archived_at = current_timestamp
WHERE name IN ('random', 'tech', 'music');

INSERT INTO rooms (id, name, description)
VALUES ('10000000-0000-4000-8000-000000000005', 'mafia', 'Mafia games hosted by MafiaBot');
