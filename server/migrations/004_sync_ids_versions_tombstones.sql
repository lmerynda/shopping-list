-- Offline-first sync (docs/native-app-plan.md):
--  * lists and items get UUID ids that clients generate, keeping every existing row and relation;
--  * every list and item write takes a new `version` from one sequence (stamped by trigger);
--  * deletes become tombstones (`deleted_at`) so the changes feed can report them.

CREATE SEQUENCE change_version;

ALTER TABLE shopping_lists ADD COLUMN new_id UUID NOT NULL DEFAULT gen_random_uuid();
ALTER TABLE items ADD COLUMN new_id UUID NOT NULL DEFAULT gen_random_uuid();
ALTER TABLE items ADD COLUMN new_list_id UUID;
ALTER TABLE list_shares ADD COLUMN new_list_id UUID;
ALTER TABLE list_item_history ADD COLUMN new_list_id UUID;

UPDATE items SET new_list_id = shopping_lists.new_id FROM shopping_lists WHERE shopping_lists.id = items.list_id;
UPDATE list_shares SET new_list_id = shopping_lists.new_id FROM shopping_lists WHERE shopping_lists.id = list_shares.list_id;
UPDATE list_item_history SET new_list_id = shopping_lists.new_id FROM shopping_lists WHERE shopping_lists.id = list_item_history.list_id;

-- Rows whose list no longer exists (old schemas without foreign keys) have nothing to point at.
DELETE FROM items WHERE new_list_id IS NULL;
DELETE FROM list_shares WHERE new_list_id IS NULL;
DELETE FROM list_item_history WHERE new_list_id IS NULL;

-- Dropping a column drops the keys and constraints that use it.
ALTER TABLE items DROP COLUMN list_id;
ALTER TABLE list_shares DROP COLUMN list_id;
ALTER TABLE list_item_history DROP COLUMN list_id;
ALTER TABLE items DROP COLUMN id;
ALTER TABLE shopping_lists DROP COLUMN id;

ALTER TABLE shopping_lists RENAME COLUMN new_id TO id;
ALTER TABLE shopping_lists ALTER COLUMN id DROP DEFAULT;
ALTER TABLE shopping_lists ADD PRIMARY KEY (id);

ALTER TABLE items RENAME COLUMN new_id TO id;
ALTER TABLE items ALTER COLUMN id DROP DEFAULT;
ALTER TABLE items ADD PRIMARY KEY (id);
ALTER TABLE items RENAME COLUMN new_list_id TO list_id;
ALTER TABLE items ALTER COLUMN list_id SET NOT NULL;
ALTER TABLE items ADD FOREIGN KEY (list_id) REFERENCES shopping_lists(id) ON DELETE CASCADE;

ALTER TABLE list_shares RENAME COLUMN new_list_id TO list_id;
ALTER TABLE list_shares ALTER COLUMN list_id SET NOT NULL;
-- Old schemas could hold duplicate share rows; keep one per (list, email).
DELETE FROM list_shares a USING list_shares b
WHERE a.ctid < b.ctid AND a.list_id = b.list_id AND a.email = b.email;
ALTER TABLE list_shares ADD PRIMARY KEY (list_id, email);
ALTER TABLE list_shares ADD FOREIGN KEY (list_id) REFERENCES shopping_lists(id) ON DELETE CASCADE;

ALTER TABLE list_item_history RENAME COLUMN new_list_id TO list_id;
ALTER TABLE list_item_history ALTER COLUMN list_id SET NOT NULL;
ALTER TABLE list_item_history ADD PRIMARY KEY (list_id, normalized_name);
ALTER TABLE list_item_history ADD FOREIGN KEY (list_id) REFERENCES shopping_lists(id) ON DELETE CASCADE;

ALTER TABLE shopping_lists ADD COLUMN deleted_at TIMESTAMPTZ;
ALTER TABLE shopping_lists ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE items ADD COLUMN deleted_at TIMESTAMPTZ;
ALTER TABLE items ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

CREATE FUNCTION stamp_change_version() RETURNS trigger AS $$
BEGIN
  NEW.version := nextval('change_version');
  RETURN NEW;
END
$$ LANGUAGE plpgsql;

CREATE TRIGGER shopping_lists_change_version BEFORE INSERT OR UPDATE ON shopping_lists
  FOR EACH ROW EXECUTE FUNCTION stamp_change_version();
CREATE TRIGGER items_change_version BEFORE INSERT OR UPDATE ON items
  FOR EACH ROW EXECUTE FUNCTION stamp_change_version();

-- Give existing rows real versions.
UPDATE shopping_lists SET version = 0;
UPDATE items SET version = 0;

CREATE INDEX shopping_lists_version ON shopping_lists (version);
CREATE INDEX items_version ON items (version);
CREATE INDEX items_list_active_name ON items (list_id, normalized_name) WHERE status = 'active' AND deleted_at IS NULL;
