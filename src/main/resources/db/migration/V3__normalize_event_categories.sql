-- Normalize legacy event categories to match amigo_backend.enums.InterestCategory
UPDATE events
SET category = CASE UPPER(TRIM(category))
    WHEN 'CONCERT' THEN 'MUSIC'
    WHEN 'FESTIVAL' THEN 'MUSIC'
    WHEN 'STAND-UP' THEN 'COMEDY'
    WHEN 'STANDUP' THEN 'COMEDY'
    WHEN 'WORKSHOP' THEN 'TECHNOLOGY'
    WHEN 'SPORTS' THEN 'SPORTS'
    WHEN 'MOVIES' THEN 'MOVIES'
    ELSE UPPER(TRIM(category))
END
WHERE category IS NOT NULL
  AND category NOT IN (
      'MUSIC', 'COMEDY', 'SPORTS', 'MOVIES', 'THEATRE',
      'PHOTOGRAPHY', 'ARTS_AND_CRAFTS', 'FOOD',
      'TECHNOLOGY', 'TRAVEL', 'GAMING', 'BOOKS'
  );
