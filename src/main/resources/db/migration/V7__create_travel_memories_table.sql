CREATE TABLE IF NOT EXISTS travel_memories (
    id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    image_url VARCHAR(1000) NOT NULL,
    cloudinary_public_id VARCHAR(500),
    caption VARCHAR(500),
    location VARCHAR(200),
    event_name VARCHAR(200),
    event_date DATE,
    is_public BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_travel_memories_user_created
    ON travel_memories (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_travel_memories_user_public_created
    ON travel_memories (user_id, is_public, created_at DESC);
