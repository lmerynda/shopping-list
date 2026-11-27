-- Each device numbers its own edits of an item (its local revision). The server remembers the highest revision it has
-- applied per item and device, so a retry of an edit (a lost answer) is recognised however many other devices edited
-- the item meanwhile, and whatever the device clock says.
CREATE TABLE IF NOT EXISTS item_pushes (
  item_id UUID NOT NULL,
  device_id UUID NOT NULL,
  rev BIGINT NOT NULL,
  PRIMARY KEY (item_id, device_id)
);
