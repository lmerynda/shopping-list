-- The device's own updatedAt for the last edit applied to an item (not clamped to server time). A push that repeats it
-- exactly is a replay and changes nothing, even when the device clock runs ahead and clamping to "now" would make the
-- replay look newer than a partner's later edit.
ALTER TABLE items ADD COLUMN IF NOT EXISTS client_updated_at TIMESTAMPTZ;
