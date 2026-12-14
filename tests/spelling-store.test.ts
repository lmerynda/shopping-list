// @vitest-environment node
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { randomUUID } from "node:crypto";
import type pg from "pg";
import { runMigrations } from "../server/migrate";
import { syncPushSchema } from "../server/schema";
import { AppStore } from "../server/store";
import { freshDatabase } from "./pg";

const minutesAgo = (minutes: number) => new Date(Date.now() - minutes * 60_000).toISOString();

describe("item names are stored in the dictionary's spelling", () => {
  let pool: pg.Pool;
  let store: AppStore;
  let owner: number;
  let listId: string;

  beforeEach(async () => {
    pool = await freshDatabase("spelling_store_test");
    store = new AppStore({ db: pool });
    await store.initialize();
    owner = (await store.signIn("owner@example.com", "Owner")).session.user.id;
    listId = randomUUID();
    await store.createList(owner, listId, "Weekend");
  });

  afterEach(async () => {
    await pool.end();
  });

  async function row(id: string) {
    const result = await pool.query<{ name: string; normalized_name: string; status: string; deleted_at: Date | null }>(
      "SELECT name, normalized_name, status, deleted_at FROM items WHERE id = $1",
      [id],
    );
    return result.rows[0];
  }

  async function history() {
    const user = await pool.query("SELECT normalized_name, display_name, use_count FROM user_item_history ORDER BY normalized_name");
    const list = await pool.query("SELECT normalized_name, display_name, use_count FROM list_item_history ORDER BY normalized_name");
    return { user: user.rows, list: list.rows };
  }

  test("an added item, its normalized name and both histories take the spelling", async () => {
    const maka = await store.addListItem(owner, listId, randomUUID(), " Maka ");
    const cukier = await store.addListItem(owner, listId, randomUUID(), "CUKEIR");

    expect(await row(maka)).toMatchObject({ name: "Mąka", normalized_name: "mąka" });
    expect(await row(cukier)).toMatchObject({ name: "CUKIER", normalized_name: "cukier" });
    const recorded = await history();
    expect(recorded.user).toEqual([
      { normalized_name: "cukier", display_name: "CUKIER", use_count: 1 },
      { normalized_name: "mąka", display_name: "Mąka", use_count: 1 },
    ]);
    expect(recorded.list).toEqual(recorded.user);
    const state = await store.getListState(owner, listId);
    expect(state.activeItems.map((item) => item.name)).toEqual(["Mąka", "CUKIER"]);
  });

  test("adding the typed or the spelled name of an item already on the list adds nothing", async () => {
    const maka = await store.addListItem(owner, listId, randomUUID(), "Mąka");
    expect(await store.addListItem(owner, listId, randomUUID(), "Maka")).toBe(maka);
    expect(await store.addListItem(owner, listId, randomUUID(), "MAKA")).toBe(maka);
    const state = await store.getListState(owner, listId);
    expect(state.activeItems.map((item) => item.name)).toEqual(["Mąka"]);
    expect((await history()).user).toEqual([{ normalized_name: "mąka", display_name: "MĄKA", use_count: 3 }]);
  });

  test("an item stored as typed before the rule counts as the same item, and a checked one comes back respelled", async () => {
    const old = randomUUID();
    const t = minutesAgo(60);
    await pool.query(
      `INSERT INTO items (id, list_id, name, normalized_name, category_key, status, created_at, updated_at, completed_at)
       VALUES ($1, $2, 'Maka', 'maka', 'other', 'completed', $3, $3, $3)`,
      [old, listId, t],
    );
    expect(await store.addListItem(owner, listId, randomUUID(), "Maka")).toBe(old);
    expect(await row(old)).toMatchObject({ name: "Mąka", normalized_name: "mąka", status: "active" });
    // Now that it is to buy under its spelling, "Mąka" finds it too.
    expect(await store.addListItem(owner, listId, randomUUID(), "Mąka")).toBe(old);
    const state = await store.getListState(owner, listId);
    expect(state.activeItems.map((item) => [item.id, item.name])).toEqual([[old, "Mąka"]]);
  });

  test("a rename takes the spelling", async () => {
    const id = await store.addListItem(owner, listId, randomUUID(), "Bread");
    await store.updateItem(owner, id, { name: "Cukeir trzcinowy" });
    expect(await row(id)).toMatchObject({ name: "Cukier trzcinowy", normalized_name: "cukier trzcinowy" });
  });

  test("synced items take the spelling, new or edited, and merge into the item of that name", async () => {
    const deviceId = randomUUID();
    const at = minutesAgo(10);
    const fresh = { id: randomUUID(), listId, name: "Sol", status: "active" as const, createdAt: at, updatedAt: at, completedAt: null, rev: 1 };
    await store.pushChanges(owner, syncPushSchema.parse({ deviceId, lists: [], items: [fresh] }));
    expect(await row(fresh.id)).toMatchObject({ name: "Sól", normalized_name: "sól" });

    const edited = { ...fresh, name: "Maslo", updatedAt: minutesAgo(5), rev: 2 };
    const result = await store.pushChanges(owner, syncPushSchema.parse({ deviceId, lists: [], items: [edited] }));
    expect(result.items).toMatchObject([{ id: fresh.id, name: "Masło" }]);
    expect(await row(fresh.id)).toMatchObject({ name: "Masło", normalized_name: "masło" });

    // Another device adds "MASLO" offline, later: it merges into the item already on the list, checked as it says.
    const other = { ...fresh, id: randomUUID(), name: "MASLO", status: "completed" as const, updatedAt: minutesAgo(1), completedAt: minutesAgo(1), rev: 1 };
    await store.pushChanges(owner, syncPushSchema.parse({ deviceId: randomUUID(), lists: [], items: [other] }));
    expect(await row(other.id)).toMatchObject({ name: "MASŁO", normalized_name: "masło" });
    expect((await row(other.id)).deleted_at).not.toBeNull();
    expect(await row(fresh.id)).toMatchObject({ name: "MASŁO", normalized_name: "masło", status: "completed" });
    expect((await history()).user.map((entry) => entry.display_name)).toEqual(["MASŁO", "Sól"]);
  });
});

describe("migration 009_respell_item_names", () => {
  let pool: pg.Pool;
  let store: AppStore;
  let owner: number;
  let wife: number;
  let listId: string;
  let otherList: string;

  const t = (minute: number) => `2026-12-01T10:${String(minute).padStart(2, "0")}:00.000Z`;

  async function insertItem(id: string, list: string, name: string, status: "active" | "completed", minute: number, deleted = false) {
    await pool.query(
      `INSERT INTO items (id, list_id, name, normalized_name, category_key, status, created_at, updated_at, completed_at, deleted_at)
       VALUES ($1, $2, $3, lower($3), 'other', $4, $5, $5, $6, $7)`,
      [id, list, name, status, t(minute), status === "completed" ? t(minute) : null, deleted ? t(minute) : null],
    );
  }

  async function insertHistory(table: string, owner: string | number, name: string, normalized: string, count: number, minute: number) {
    const column = table === "user_item_history" ? "user_id" : "list_id";
    await pool.query(
      `INSERT INTO ${table} (${column}, normalized_name, display_name, use_count, last_used_at) VALUES ($1, $2, $3, $4, $5)`,
      [owner, normalized, name, count, t(minute)],
    );
  }

  beforeEach(async () => {
    pool = await freshDatabase("respell_migration_test");
    store = new AppStore({ db: pool });
    await store.initialize();
    owner = (await store.signIn("owner@example.com", "Owner")).session.user.id;
    wife = (await store.signIn("wife@example.com", "Wife")).session.user.id;
    listId = randomUUID();
    otherList = randomUUID();
    await store.createList(owner, listId, "Weekend");
    await store.createList(owner, otherList, "Party");
  });

  afterEach(async () => {
    await pool.end();
  });

  /** Seeds rows as the server stored them before the spelling rule, then runs the migration as a deploy would. */
  async function seedAndMigrate(beforeMigrating: () => Promise<void> = async () => {}) {
    const ids = Object.fromEntries(
      ["makaActive", "makaSpelledChecked", "cukeirChecked", "cukierChecked", "solA", "solB", "seler", "ser", "tombstone", "partyMaka", "kasze"].map(
        (key) => [key, randomUUID()],
      ),
    );
    // Weekend: "Maka" to buy and "Mąka" checked collapse; "Cukeir" and "Cukier" both checked collapse (newer kept);
    // "Sol" and "SOL" both to buy collapse (newer kept); Ser and Seler, kasze stay apart; a tombstone is respelled only.
    await insertItem(ids.makaActive, listId, "Maka", "active", 1);
    await insertItem(ids.makaSpelledChecked, listId, "Mąka", "completed", 9);
    await insertItem(ids.cukeirChecked, listId, "Cukeir", "completed", 2);
    await insertItem(ids.cukierChecked, listId, "Cukier", "completed", 3);
    await insertItem(ids.solA, listId, "Sol", "active", 4);
    await insertItem(ids.solB, listId, "SOL", "active", 5);
    await insertItem(ids.seler, listId, "Seler", "active", 6);
    await insertItem(ids.ser, listId, "Ser", "active", 6);
    await insertItem(ids.kasze, listId, "kasze", "active", 6);
    await insertItem(ids.tombstone, listId, "Cukeir", "active", 7, true);
    // Another list's "Maka" is its own item.
    await insertItem(ids.partyMaka, otherList, "Maka", "active", 8);

    await insertHistory("user_item_history", owner, "Maka", "maka", 3, 20);
    await insertHistory("user_item_history", owner, "Mąka", "mąka", 1, 10);
    await insertHistory("user_item_history", owner, "Cukeir", "cukeir", 2, 30);
    await insertHistory("user_item_history", owner, "Ser", "ser", 6, 40);
    await insertHistory("user_item_history", owner, "Seler", "seler", 5, 41);
    await insertHistory("user_item_history", wife, "MAKA", "maka", 4, 50);
    await insertHistory("list_item_history", listId, "Maka", "maka", 2, 11);
    await insertHistory("list_item_history", listId, "Mąka", "mąka", 5, 12);
    await insertHistory("list_item_history", listId, "Cukeir", "cukeir", 1, 13);
    await insertHistory("list_item_history", otherList, "Maka", "maka", 1, 14);

    await beforeMigrating();
    await pool.query("DELETE FROM schema_migrations WHERE version = '009_respell_item_names'");
    await runMigrations(pool);
    return ids;
  }

  async function items() {
    const result = await pool.query<{ id: string; list_id: string; name: string; normalized_name: string; status: string; deleted_at: Date | null; merged_into: string | null; updated_at: Date }>(
      "SELECT id, list_id, name, normalized_name, status, deleted_at, merged_into, updated_at FROM items",
    );
    return new Map(result.rows.map((row) => [row.id, row]));
  }

  test("respells items, keeps one live item per name on each list, and merges both histories", async () => {
    const ids = await seedAndMigrate();
    const after = await items();
    const live = (id: string) => after.get(id)!.deleted_at === null;

    // Maka (to buy) and Mąka (checked): the one to buy is kept, respelled; the checked one merges into it.
    expect(after.get(ids.makaActive)).toMatchObject({ name: "Mąka", normalized_name: "mąka", status: "active", merged_into: null });
    expect(live(ids.makaActive)).toBe(true);
    expect(after.get(ids.makaSpelledChecked)).toMatchObject({ merged_into: ids.makaActive });
    expect(live(ids.makaSpelledChecked)).toBe(false);
    // Both checked: the most recently changed is kept.
    expect(after.get(ids.cukierChecked)).toMatchObject({ name: "Cukier", merged_into: null });
    expect(live(ids.cukierChecked)).toBe(true);
    expect(after.get(ids.cukeirChecked)).toMatchObject({ name: "Cukier", normalized_name: "cukier", merged_into: ids.cukierChecked });
    // Both to buy: one item to buy, the newer, in its own case.
    expect(after.get(ids.solB)).toMatchObject({ name: "SÓL", status: "active", merged_into: null });
    expect(after.get(ids.solA)).toMatchObject({ name: "Sól", merged_into: ids.solB });
    expect(live(ids.solA)).toBe(false);
    // Distinct words stay apart and unchanged; another list's item is its own; a tombstone is only respelled.
    for (const [id, name] of [[ids.seler, "Seler"], [ids.ser, "Ser"], [ids.kasze, "kasze"]]) {
      expect(after.get(id)).toMatchObject({ name, merged_into: null });
      expect(live(id)).toBe(true);
    }
    expect(after.get(ids.partyMaka)).toMatchObject({ name: "Mąka", merged_into: null });
    expect(live(ids.partyMaka)).toBe(true);
    expect(after.get(ids.tombstone)).toMatchObject({ name: "Cukier", merged_into: null });
    // A respelling is no one's edit: edit times stay.
    expect(after.get(ids.makaActive)!.updated_at.toISOString()).toBe(t(1));

    const state = await store.getListState(owner, listId);
    expect(state.activeItems.map((item) => item.name).sort()).toEqual(["kasze", "Mąka", "Ser", "Seler", "SÓL"].sort());
    expect(state.completedItems.map((item) => item.name)).toEqual(["Cukier"]);

    const userHistory = await pool.query(
      "SELECT user_id, normalized_name, display_name, use_count, last_used_at FROM user_item_history ORDER BY user_id, normalized_name",
    );
    expect(userHistory.rows.map((row) => [row.user_id, row.normalized_name, row.display_name, row.use_count, row.last_used_at.toISOString()])).toEqual([
      [owner, "cukier", "Cukier", 2, t(30)],
      [owner, "mąka", "Mąka", 3, t(20)],
      [owner, "seler", "Seler", 5, t(41)],
      [owner, "ser", "Ser", 6, t(40)],
      [wife, "mąka", "MĄKA", 4, t(50)],
    ]);
    const listHistory = await pool.query(
      "SELECT list_id, normalized_name, display_name, use_count, last_used_at FROM list_item_history ORDER BY list_id = $1 DESC, normalized_name",
      [listId],
    );
    expect(listHistory.rows.map((row) => [row.list_id, row.normalized_name, row.display_name, row.use_count, row.last_used_at.toISOString()])).toEqual([
      [listId, "cukier", "Cukier", 1, t(13)],
      [listId, "mąka", "Mąka", 5, t(12)],
      [otherList, "mąka", "Mąka", 1, t(14)],
    ]);
  });

  test("respelled and merged items reach devices through the changes feed", async () => {
    let cursor = 0;
    const ids = await seedAndMigrate(async () => {
      cursor = (await store.getChanges(owner, 0, 1000)).cursor;
    });
    const changes = await store.getChanges(owner, cursor, 1000);
    const byId = new Map(changes.items.map((item) => [item.id, item]));
    expect(byId.get(ids.makaActive)).toMatchObject({ name: "Mąka", deleted: false });
    expect(byId.get(ids.makaSpelledChecked)).toMatchObject({ deleted: true });
    expect(byId.has(ids.seler)).toBe(false); // unchanged rows are not sent again
  });

  test("running it again changes nothing", async () => {
    await seedAndMigrate();
    const snapshot = async () =>
      (await pool.query("SELECT id, name, normalized_name, version, deleted_at, merged_into FROM items ORDER BY id")).rows;
    const histories = async () => [
      (await pool.query("SELECT * FROM user_item_history ORDER BY user_id, normalized_name")).rows,
      (await pool.query("SELECT * FROM list_item_history ORDER BY list_id, normalized_name")).rows,
    ];
    const first = [await snapshot(), await histories()];
    await pool.query("DELETE FROM schema_migrations WHERE version = '009_respell_item_names'");
    await runMigrations(pool);
    expect([await snapshot(), await histories()]).toEqual(first);
  });

  test("migration 010 respells names stored before the dictionary had mięsa", async () => {
    const id = randomUUID();
    await insertItem(id, listId, "Kawał miesa", "completed", 1);
    await insertHistory("user_item_history", owner, "Kawał miesa", "kawał miesa", 2, 20);
    await pool.query("DELETE FROM schema_migrations WHERE version = '010_respell_item_names_miesa'");
    await runMigrations(pool);
    expect((await items()).get(id)).toMatchObject({ name: "Kawał mięsa", normalized_name: "kawał mięsa", deleted_at: null });
    const history = await pool.query("SELECT display_name, normalized_name FROM user_item_history WHERE user_id = $1", [owner]);
    expect(history.rows).toEqual([{ display_name: "Kawał mięsa", normalized_name: "kawał mięsa" }]);
  });

  test("an empty database migrates", async () => {
    await pool.query("TRUNCATE items, user_item_history, list_item_history");
    await pool.query("DELETE FROM schema_migrations WHERE version = '009_respell_item_names'");
    await runMigrations(pool);
    const applied = await pool.query("SELECT 1 FROM schema_migrations WHERE version = '009_respell_item_names'");
    expect(applied.rowCount).toBe(1);
  });

  test("a code migration that fails leaves nothing behind and is not recorded", async () => {
    await insertItem(randomUUID(), listId, "Maka", "active", 1);
    await expect(
      runMigrations(pool, {
        "999_fails": async (db) => {
          await db.query("UPDATE items SET name = 'changed'");
          throw new Error("boom");
        },
      }),
    ).rejects.toThrow("boom");
    expect((await pool.query("SELECT name FROM items")).rows).toEqual([{ name: "Maka" }]);
    expect((await pool.query("SELECT 1 FROM schema_migrations WHERE version = '999_fails'")).rowCount).toBe(0);
  });
});
