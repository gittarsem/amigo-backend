-- Align buddy_requests, connections, and conversations with Spring Boot JPA entities
ALTER TABLE buddy_requests
    ALTER COLUMN event_id DROP NOT NULL;

ALTER TABLE buddy_requests
    DROP CONSTRAINT IF EXISTS buddy_requests_event_id_fkey;

ALTER TABLE buddy_requests
    ADD CONSTRAINT buddy_requests_event_id_fkey
        FOREIGN KEY (event_id) REFERENCES events(id) ON DELETE CASCADE;

CREATE UNIQUE INDEX IF NOT EXISTS uk_buddy_requests_pending_pair
    ON buddy_requests (LEAST(sender_id, receiver_id), GREATEST(sender_id, receiver_id))
    WHERE status = 'PENDING';

ALTER TABLE connections
    DROP CONSTRAINT IF EXISTS connections_event_id_fkey;

ALTER TABLE connections
    ADD CONSTRAINT connections_event_id_fkey
        FOREIGN KEY (event_id) REFERENCES events(id) ON DELETE SET NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uk_connections_pair
    ON connections (LEAST(user1_id, user2_id), GREATEST(user1_id, user2_id));

ALTER TABLE conversations
    DROP CONSTRAINT IF EXISTS conversations_check;

ALTER TABLE conversations
    ADD CONSTRAINT conversations_check CHECK (
        (conversation_type::text = 'DUO'::text AND clan_id IS NULL)
        OR (conversation_type::text = 'CLAN'::text AND clan_id IS NOT NULL AND duo_id IS NULL)
    );
