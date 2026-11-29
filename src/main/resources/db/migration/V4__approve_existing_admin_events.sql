-- Approve any future ADMIN-created events that were created in PENDING_REVIEW before immediate admin publishing
UPDATE events
SET status = 'APPROVED',
    updated_at = NOW() AT TIME ZONE 'Asia/Kolkata'
WHERE source_type = 'ADMIN'
  AND status = 'PENDING_REVIEW'
  AND (end_time IS NULL OR end_time > NOW() AT TIME ZONE 'Asia/Kolkata');
