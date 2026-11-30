-- V10: User discovery visibility flag and filtering/location indexes

ALTER TABLE user_profiles
    ADD COLUMN IF NOT EXISTS is_public BOOLEAN NOT NULL DEFAULT TRUE;

CREATE INDEX IF NOT EXISTS idx_users_role_status
    ON users (role, status);

CREATE INDEX IF NOT EXISTS idx_users_lat_lng
    ON users (latitude, longitude)
    WHERE latitude IS NOT NULL AND longitude IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_user_profiles_public
    ON user_profiles (is_public);

CREATE INDEX IF NOT EXISTS idx_user_profiles_city_lower
    ON user_profiles (LOWER(city));
