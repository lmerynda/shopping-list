// @vitest-environment node
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { readFile } from "node:fs/promises";
import type pg from "pg";
import { AppStore } from "../server/store";
import { freshDatabase } from "./pg";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

describe("migration 004 (UUID ids, versions, tombstones)", () => {
  let pool: pg.Pool;

  beforeEach(async () => {
    pool = await freshDatabase("migration_test");
    // The schema as production has it before 004: integer ids.
    await pool.query(await readFile("server/migrations/001_initial.sql", "utf8"));
    await pool.query(await readFile("server/migrations/002_create_default_shares.sql", "utf8"));
    const t = "2026-01-02T03:04:05.000Z";
    await pool.query(`
      INSERT INTO users (email, display_name, created_at) VALUES ('owner@example.com', 'Owner', '${t}'), ('wife@example.com', 'Wife', '${t}');
      INSERT INTO shopping_lists (owner_id, name, created_at) VALUES (1, 'Groceries', '${t}'), (1, 'Żabka zakupy', '${t}');
      INSERT INTO list_shares (list_id, email, created_at) VALUES (1, 'wife@example.com', '${t}'), (1, 'friend@example.com', '${t}');
      INSERT INTO items (list_id, name, normalized_name, category_key, status, created_at, updated_at, completed_at) VALUES
        (1, 'Milk', 'milk', 'dairy', 'active', '${t}', '${t}', NULL),
        (1, 'Bread', 'bread', 'bakery', 'completed', '${t}', '${t}', '${t}'),
        (2, 'Jabłka', 'jabłka', 'other', 'active', '${t}', '${t}', NULL);
      INSERT INTO list_item_history (list_id, normalized_name, display_name, use_count, last_used_at) VALUES (1, 'milk', 'Milk', 3, '${t}');
    `);
  });

  afterEach(async () => {
    await pool.end();
  });

  test("keeps every list, item, share and history row, now keyed by UUID", async () => {
    await new AppStore({ db: pool }).initialize();

    const lists = await pool.query<{ id: string; name: string; version: string }>("SELECT id, name, version FROM shopping_lists ORDER BY name");
    expect(lists.rows.map((row) => row.name)).toEqual(["Groceries", "Żabka zakupy"]);
    for (const row of lists.rows) {
      expect(row.id).toMatch(UUID);
      expect(Number(row.version)).toBeGreaterThan(0);
    }
    const groceries = lists.rows[0].id;
    const zabka = lists.rows[1].id;

    const items = await pool.query<{ id: string; list_id: string; name: string }>("SELECT id, list_id, name FROM items ORDER BY name");
    expect(items.rows.map((row) => [row.name, row.list_id])).toEqual([
      ["Bread", groceries],
      ["Jabłka", zabka],
      ["Milk", groceries],
    ]);
    items.rows.forEach((row) => expect(row.id).toMatch(UUID));

    const shares = await pool.query<{ email: string }>("SELECT email FROM list_shares WHERE list_id = $1 ORDER BY email", [groceries]);
    expect(shares.rows.map((row) => row.email)).toEqual(["friend@example.com", "wife@example.com"]);

    const history = await pool.query("SELECT 1 FROM list_item_history WHERE list_id = $1 AND normalized_name = 'milk'", [groceries]);
    expect(history.rowCount).toBe(1);
  });

  test("the migrated data works through the store, with counts not multiplied by shares", async () => {
    const store = new AppStore({ db: pool });
    await store.initialize();

    const ownerLists = await store.getListSummaries(1);
    expect(ownerLists.find((list) => list.name === "Groceries")).toMatchObject({ activeCount: 1, completedCount: 1, shared: false });

    const wifeLists = await store.getListSummaries(2);
    expect(wifeLists).toHaveLength(1);
    expect(wifeLists[0]).toMatchObject({ name: "Groceries", shared: true, ownerName: "Owner", activeCount: 1 });
  });

  test("every later write stamps a newer version", async () => {
    const store = new AppStore({ db: pool });
    await store.initialize();
    const before = await pool.query<{ max: string }>("SELECT max(version) FROM items");
    const milk = await pool.query<{ id: string }>("SELECT id FROM items WHERE name = 'Milk'");

    await store.updateItem(1, milk.rows[0].id, { status: "completed" });

    const after = await pool.query<{ version: string }>("SELECT version FROM items WHERE id = $1", [milk.rows[0].id]);
    expect(Number(after.rows[0].version)).toBeGreaterThan(Number(before.rows[0].max));
  });
});
