-- One item per name: when a device's new item merges into an item already on the list, the device's id is kept as a
-- tombstone that points at the item it merged into. A later, newer edit sent under that id (the device never heard of
-- the merge) then updates the surviving item, while an exact replay stays a no-op.
ALTER TABLE items ADD COLUMN IF NOT EXISTS merged_into UUID;
