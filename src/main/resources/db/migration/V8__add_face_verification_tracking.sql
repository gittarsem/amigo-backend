ALTER TABLE users
    ADD COLUMN IF NOT EXISTS verification_status VARCHAR(30) NOT NULL DEFAULT 'NOT_STARTED',
    ADD COLUMN IF NOT EXISTS verified_at TIMESTAMP WITHOUT TIME ZONE,
    ADD COLUMN IF NOT EXISTS verification_model_version VARCHAR(50),
    ADD COLUMN IF NOT EXISTS last_verification_attempt DATE,
    ADD COLUMN IF NOT EXISTS verification_attempts_today INTEGER NOT NULL DEFAULT 0;

CREATE TABLE IF NOT EXISTS face_verification_challenges (
    challenge_id VARCHAR(120) PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    expires_at TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    used BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_face_challenges_user_created
    ON face_verification_challenges (user_id, created_at DESC);
