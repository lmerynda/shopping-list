// @vitest-environment node
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { randomUUID } from "node:crypto";
import { readFile } from "node:fs/promises";
import type pg from "pg";
import { AppStore, SESSION_TTL_MS } from "../server/store";
import { freshDatabase } from "./pg";
import { shareSettingsSchema } from "../server/schema";

describe("AppStore", () => {
  let store: AppStore;
  let pool: pg.Pool;

  beforeEach(async () => {
    pool = await freshDatabase("store_test");
    store = new AppStore({ db: pool });
    await store.initialize();
  });

  afterEach(async () => {
    await store.close();
    await pool.end();
  });

  test("creates a default list on sign in", async () => {
    const code = await store.requestMagicCode("owner@example.com", "Owner");
    const session = await store.verifyMagicCode("owner@example.com", code);
    const summaries = await store.getListSummaries(session!.session.user.id);

    expect(summaries).toMatchObject([
      {
        name: "Groceries",
        activeCount: 0,
        completedCount: 0,
        shared: false,
      },
    ]);
  });

  test("extends valid sessions when they are used", async () => {
    const code = await store.requestMagicCode("owner@example.com", "Owner");
    const session = await store.verifyMagicCode("owner@example.com", code);
    const token = session!.token;
    await pool.query("UPDATE sessions SET expires_at = now() + interval '1 second'");

    expect(await store.getUserIdFromToken(token)).toBe(session!.session.user.id);
    const row = await pool.query<{ expires_at: Date }>("SELECT expires_at FROM sessions");
    expect(row.rows[0].expires_at.getTime()).toBeGreaterThan(Date.now() + SESSION_TTL_MS - 60_000);
  });

  test("rejects and removes expired sessions", async () => {
    const code = await store.requestMagicCode("owner@example.com", "Owner");
    const session = await store.verifyMagicCode("owner@example.com", code);
    await pool.query("UPDATE sessions SET expires_at = now() - interval '1 second'");

    expect(await store.getUserIdFromToken(session!.token)).toBeNull();
    expect((await pool.query("SELECT 1 FROM sessions")).rowCount).toBe(0);
  });

  test("sessions survive a server restart and store only a hash of the token", async () => {
    const session = await store.devLogin("owner@example.com", "Owner");
    const restarted = new AppStore({ db: pool });

    expect(await restarted.getUserIdFromToken(session.token)).toBe(session.session.user.id);
    const row = await pool.query<{ token_hash: string }>("SELECT token_hash FROM sessions");
    expect(row.rows[0].token_hash).not.toContain(session.token);
    expect(await restarted.getUserIdFromToken(session.token + "x")).toBeNull();
    expect(await restarted.getUserIdFromToken("")).toBeNull();
    expect(await restarted.getUserIdFromToken(undefined)).toBeNull();
  });

  test("adds items to a specific list", async () => {
    const code = await store.requestMagicCode("owner@example.com", "Owner");
    const session = await store.verifyMagicCode("owner@example.com", code);
    const groceries = (await store.getListSummaries(session!.session.user.id))[0];
    const hardwareId = await store.createList(session!.session.user.id, randomUUID(), "Hardware");

    await store.addListItem(session!.session.user.id, hardwareId, randomUUID(), "Trash bags");

    const groceriesState = await store.getListState(session!.session.user.id, groceries.id);
    const hardwareState = await store.getListState(session!.session.user.id, hardwareId);
    expect(groceriesState.activeItems).toHaveLength(0);
    expect(hardwareState.activeItems[0]?.name).toBe("Trash bags");
  });

  test("lets owners delete lists", async () => {
    const code = await store.requestMagicCode("owner@example.com", "Owner");
    const session = await store.verifyMagicCode("owner@example.com", code);
    const groceries = (await store.getListSummaries(session!.session.user.id))[0];

    await store.deleteList(session!.session.user.id, groceries.id);
    const nextCode = await store.requestMagicCode("owner@example.com", "Owner");
    await store.verifyMagicCode("owner@example.com", nextCode);

    expect(await store.getListSummaries(session!.session.user.id)).toHaveLength(0);
  });

  test("survives Postgres dropping its idle connections and keeps working", async () => {
    const owned = new AppStore({ connectionString: "postgresql://shopping:shopping@127.0.0.1:54329/store_test" });
    try {
      const session = await owned.devLogin("owner@example.com", "Owner");
      // Kill every other connection to this database, like a Postgres restart does to idle clients.
      await pool.query(
        "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = 'store_test' AND pid <> pg_backend_pid()",
      );
      await new Promise((resolve) => setTimeout(resolve, 200));
      expect(await owned.getUserIdFromToken(session.token)).toBe(session.session.user.id);
    } finally {
      await owned.close();
    }
  });

  test("deleting a list leaves a tombstone and refuses further writes to it", async () => {
    const session = await store.devLogin("owner@example.com", "Owner");
    const userId = session.session.user.id;
    const listId = await store.createList(userId, randomUUID(), "Party");
    const itemId = await store.addListItem(userId, listId, randomUUID(), "Chips");

    await store.deleteList(userId, listId);

    const row = await pool.query<{ deleted_at: Date | null }>("SELECT deleted_at FROM shopping_lists WHERE id = $1", [listId]);
    expect(row.rows[0].deleted_at).not.toBeNull();
    expect((await pool.query("SELECT 1 FROM items WHERE list_id = $1", [listId])).rowCount).toBe(0);
    await expect(store.getListState(userId, listId)).rejects.toThrow(/forbidden/i);
    await expect(store.addListItem(userId, listId, randomUUID(), "Dip")).rejects.toThrow(/forbidden/i);
    await expect(store.updateItem(userId, itemId, { status: "completed" })).rejects.toThrow(/not found/i);
    await expect(store.deleteList(userId, listId)).rejects.toThrow(/forbidden/i);
  });

  test("only the owner can delete a list", async () => {
    const owner = await store.devLogin("owner@example.com", "Owner");
    await store.updateDefaultShareEmails(owner.session.user.id, ["wife@example.com"]);
    const listId = await store.createList(owner.session.user.id, randomUUID(), "Shared");
    const wife = await store.devLogin("wife@example.com", "Wife");

    await expect(store.deleteList(wife.session.user.id, listId)).rejects.toThrow(/forbidden/i);
    expect((await store.getListState(owner.session.user.id, listId)).list.name).toBe("Shared");
  });

  test("creating a list or item twice with the same id keeps one row", async () => {
    const session = await store.devLogin("owner@example.com", "Owner");
    const userId = session.session.user.id;
    const listId = randomUUID();
    const itemId = randomUUID();

    await store.createList(userId, listId, "Retry");
    await store.createList(userId, listId, "Retry");
    await store.addListItem(userId, listId, itemId, "Eggs");
    await store.updateItem(userId, itemId, { status: "completed" });
    await store.addListItem(userId, listId, itemId, "Eggs");

    expect((await store.getListSummaries(userId)).filter((list) => list.id === listId)).toHaveLength(1);
    const state = await store.getListState(userId, listId);
    expect(state.activeItems).toHaveLength(0);
    expect(state.completedItems.map((item) => item.id)).toEqual([itemId]);
  });

  test("adding a name that is checked on the list puts that item back instead of adding a second", async () => {
    const userId = (await store.devLogin("owner@example.com", "Owner")).session.user.id;
    const listId = randomUUID();
    await store.createList(userId, listId, "Weekend");
    const milk = await store.addListItem(userId, listId, randomUUID(), "Milk");
    await store.updateItem(userId, milk, { status: "completed" });

    const again = await store.addListItem(userId, listId, randomUUID(), "MILK ");
    expect(again).toBe(milk);
    const state = await store.getListState(userId, listId);
    expect(state.activeItems.map((item) => [item.id, item.name])).toEqual([[milk, "MILK"]]);
    expect(state.completedItems).toEqual([]);
  });

  test("a retried add that put a checked item back does not put it back again after a later check", async () => {
    const userId = (await store.devLogin("owner@example.com", "Owner")).session.user.id;
    const listId = randomUUID();
    await store.createList(userId, listId, "Weekend");
    const milk = await store.addListItem(userId, listId, randomUUID(), "Milk");
    await store.updateItem(userId, milk, { status: "completed" });

    const request = randomUUID();
    expect(await store.addListItem(userId, listId, request, "Milk")).toBe(milk); // puts Milk back
    await store.updateItem(userId, milk, { status: "completed" }); // a partner buys it
    expect(await store.addListItem(userId, listId, request, "Milk")).toBe(milk); // the same request, retried

    const state = await store.getListState(userId, listId);
    expect(state.activeItems).toEqual([]);
    expect(state.completedItems.map((item) => item.id)).toEqual([milk]);
  });

  test("default sharing takes at most 20 addresses the sync push would accept", () => {
    const ok = (emails: string[]) => shareSettingsSchema.safeParse({ emails }).success;
    expect(ok(Array.from({ length: 20 }, (_, i) => `p${i}@example.com`))).toBe(true);
    expect(ok(Array.from({ length: 21 }, (_, i) => `p${i}@example.com`))).toBe(false);
    expect(ok(["ana@example.c"])).toBe(false);
    expect(ok([`${"a".repeat(250)}@x.io`])).toBe(false);
  });

  test("shares new lists with default share emails", async () => {
    const ownerCode = await store.requestMagicCode("owner@example.com", "Owner");
    const ownerSession = await store.verifyMagicCode("owner@example.com", ownerCode);
    await store.updateDefaultShareEmails(ownerSession!.session.user.id, ["wife@example.com"]);
    const sharedListId = await store.createList(ownerSession!.session.user.id, randomUUID(), "Hardware");

    const memberCode = await store.requestMagicCode("wife@example.com", "Wife");
    const memberSession = await store.verifyMagicCode("wife@example.com", memberCode);
    const summaries = await store.getListSummaries(memberSession!.session.user.id);

    expect(summaries).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          id: sharedListId,
          name: "Hardware",
          shared: true,
          ownerName: "Owner",
        }),
      ]),
    );
  });

  test("records item history and returns merged suggestions", async () => {
    const ownerCode = await store.requestMagicCode("owner@example.com", "Owner");
    const ownerSession = await store.verifyMagicCode("owner@example.com", ownerCode);
    const groceries = (await store.getListSummaries(ownerSession!.session.user.id))[0];

    await store.addListItem(ownerSession!.session.user.id, groceries.id, randomUUID(), "Milk");
    await store.addListItem(ownerSession!.session.user.id, groceries.id, randomUUID(), "Maple syrup");

    const suggestions = await store.getItemSuggestions(ownerSession!.session.user.id, groceries.id, "m");

    expect(suggestions.map((suggestion) => suggestion.name)).toContain("Milk");
    expect(suggestions.map((suggestion) => suggestion.name)).toContain("Maple syrup");

    const catalogSuggestions = await store.getItemSuggestions(ownerSession!.session.user.id, groceries.id, "br");
    expect(catalogSuggestions).toContainEqual({
      name: "Bread",
      normalizedName: "bread",
      source: "catalog",
    });
  });

  test("does not duplicate an already active list item", async () => {
    const ownerCode = await store.requestMagicCode("owner@example.com", "Owner");
    const ownerSession = await store.verifyMagicCode("owner@example.com", ownerCode);
    const groceries = (await store.getListSummaries(ownerSession!.session.user.id))[0];

    await store.addListItem(ownerSession!.session.user.id, groceries.id, randomUUID(), "Milk");
    await store.addListItem(ownerSession!.session.user.id, groceries.id, randomUUID(), " milk ");

    const state = await store.getListState(ownerSession!.session.user.id, groceries.id);
    expect(state.activeItems).toHaveLength(1);
    expect(state.activeItems[0].name).toBe("Milk");
  });

  test("requires list access for suggestions", async () => {
    const ownerCode = await store.requestMagicCode("owner@example.com", "Owner");
    const ownerSession = await store.verifyMagicCode("owner@example.com", ownerCode);
    const groceries = (await store.getListSummaries(ownerSession!.session.user.id))[0];

    const otherCode = await store.requestMagicCode("other@example.com", "Other");
    const otherSession = await store.verifyMagicCode("other@example.com", otherCode);

    await expect(store.getItemSuggestions(otherSession!.session.user.id, groceries.id, "")).rejects.toThrow(/forbidden/i);
  });

  test("default_shares repair migration creates the missing table", async () => {
    const stalePool = await freshDatabase("store_test_stale");
    try {
      await stalePool.query(`
        CREATE TABLE users (
          id SERIAL PRIMARY KEY,
          email TEXT NOT NULL UNIQUE,
          display_name TEXT NOT NULL,
          created_at TIMESTAMPTZ NOT NULL
        )
      `);
      await stalePool.query(await readFile("server/migrations/002_create_default_shares.sql", "utf8"));
      await stalePool.query("INSERT INTO users (email, display_name, created_at) VALUES ($1, $2, $3)", [
        "owner@example.com",
        "Owner",
        new Date().toISOString(),
      ]);
      await expect(
        stalePool.query("INSERT INTO default_shares (user_id, email, created_at) VALUES (1, $1, $2)", [
          "wife@example.com",
          new Date().toISOString(),
        ]),
      ).resolves.toBeDefined();
    } finally {
      await stalePool.end();
    }
  });

  test("runMigrations creates all expected relations used by the app", async () => {
    for (const relation of [
      "users", "magic_codes", "shopping_lists", "list_shares", "items",
      "user_item_history", "list_item_history", "default_shares", "schema_migrations",
    ]) {
      await expect(pool.query(`SELECT 1 FROM ${relation} LIMIT 0`)).resolves.toBeDefined();
    }
  });

  test("runMigrations is idempotent", async () => {
    await store.initialize();
    await store.initialize();
    const applied = await pool.query<{ version: string }>("SELECT version FROM schema_migrations ORDER BY version");
    expect(applied.rows.map((row) => row.version)).toEqual([...new Set(applied.rows.map((row) => row.version))]);
  });

  test("runMigrations upgrades an old shopping_lists schema without owner_id", async () => {
    const oldPool = await freshDatabase("store_test_old");
    try {
      await oldPool.query(`
        CREATE TABLE users (
          id SERIAL PRIMARY KEY,
          email TEXT NOT NULL UNIQUE,
          display_name TEXT NOT NULL,
          created_at TIMESTAMPTZ NOT NULL
        );
        CREATE TABLE shopping_lists (
          id SERIAL PRIMARY KEY,
          name TEXT NOT NULL,
          created_at TIMESTAMPTZ NOT NULL
        );
        CREATE TABLE list_shares (list_id INTEGER, email TEXT, created_at TIMESTAMPTZ);
        CREATE TABLE items (
          id SERIAL PRIMARY KEY,
          list_id INTEGER,
          name TEXT NOT NULL,
          normalized_name TEXT NOT NULL,
          category_key TEXT NOT NULL,
          status TEXT NOT NULL,
          created_at TIMESTAMPTZ NOT NULL,
          updated_at TIMESTAMPTZ NOT NULL,
          completed_at TIMESTAMPTZ
        );
      `);
      const nowIso = new Date().toISOString();
      await oldPool.query("INSERT INTO users (email, display_name, created_at) VALUES ($1, $2, $3)", [
        "owner@example.com",
        "Owner",
        nowIso,
      ]);
      await oldPool.query("INSERT INTO shopping_lists (name, created_at) VALUES ($1, $2)", ["OldList", nowIso]);

      const oldStore = new AppStore({ db: oldPool });
      await oldStore.initialize();

      const owner = await oldPool.query<{ id: number }>("SELECT id FROM users WHERE email = 'owner@example.com'");
      const summaries = await oldStore.getListSummaries(owner.rows[0].id);
      expect(summaries.map((summary) => summary.name)).toContain("OldList");
    } finally {
      await oldPool.end();
    }
  });
});
