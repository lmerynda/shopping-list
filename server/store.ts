import { createHash, randomBytes, randomUUID } from "node:crypto";
import pg from "pg";
import { DEFAULT_CATEGORIES, inferDefaultCategory, normalizeItemName, sortCategories } from "../src/lib/categories.js";
import { ITEM_CATALOG } from "../src/lib/itemCatalog.js";
import type { ItemSuggestion, SessionPayload, ShoppingListState, ShoppingListSummary } from "../src/lib/types.js";
import { runMigrations } from "./migrate.js";
import type { SyncPush } from "./schema.js";

export const SESSION_TTL_MS = 7 * 24 * 60 * 60 * 1000;

type Queryable = Pick<pg.PoolClient, "query">;

// Every list and item write runs under this lock, so change versions are handed out in commit order and
// a client reading the changes feed can never skip a version that commits late.
const WRITE_LOCK = 7_406_001;

type UserRecord = {
  id: number;
  email: string;
  displayname: string;
};

type ItemRecord = {
  id: string;
  listid: string;
  name: string;
  status: "active" | "completed";
  completedat: string | null;
};

type HistoryRecord = {
  normalizedname: string;
  displayname: string;
  usecount: number | string;
  lastusedat: string;
};

export type SyncList = {
  id: string;
  name: string;
  ownerId: number;
  ownerName: string;
  createdAt: string;
  deleted: boolean;
  version: number;
  /** Who the list is shared with: told to its owner only (members get []). */
  shareEmails: string[];
};

export type SyncItem = {
  id: string;
  listId: string;
  name: string;
  normalizedName: string;
  categoryKey: string;
  status: "active" | "completed";
  createdAt: string;
  updatedAt: string;
  completedAt: string | null;
  deleted: boolean;
  version: number;
};

export type Gone = { id: string; gone: true };

export type SyncPushResult = {
  lists: Array<SyncList | Gone>;
  items: Array<SyncItem | Gone>;
  touchedListIds: string[];
};

export type SyncChanges = { cursor: number; hasMore: boolean; lists: SyncList[]; items: SyncItem[] };

type SyncListRecord = {
  id: string;
  name: string;
  ownerid: number;
  ownername: string;
  createdat: Date;
  deletedat: Date | null;
  version: string;
  shareemails: string[];
};

type SyncItemRecord = {
  id: string;
  listid: string;
  name: string;
  normalizedname: string;
  categorykey: string;
  status: "active" | "completed";
  createdat: Date;
  updatedat: Date;
  completedat: Date | null;
  deletedat: Date | null;
  version: string;
};

const SYNC_LIST_SELECT = `
  SELECT shopping_lists.id, shopping_lists.name, shopping_lists.owner_id AS ownerId, owner.display_name AS ownerName,
         shopping_lists.created_at AS createdAt, shopping_lists.deleted_at AS deletedAt, shopping_lists.version,
         ARRAY(SELECT list_shares.email FROM list_shares WHERE list_shares.list_id = shopping_lists.id ORDER BY list_shares.email)
           AS shareEmails
  FROM shopping_lists JOIN users owner ON owner.id = shopping_lists.owner_id`;

const SYNC_ITEM_SELECT = `
  SELECT items.id, items.list_id AS listId, items.name, items.normalized_name AS normalizedName,
         items.category_key AS categoryKey, items.status, items.created_at AS createdAt, items.updated_at AS updatedAt,
         items.completed_at AS completedAt, items.deleted_at AS deletedAt, items.version
  FROM items`;

/** [viewerId]: only the owner is told who the list is shared with. */
function mapSyncList(row: SyncListRecord, viewerId: number): SyncList {
  return {
    id: row.id,
    name: row.name,
    ownerId: row.ownerid,
    ownerName: row.ownername,
    createdAt: row.createdat.toISOString(),
    deleted: row.deletedat !== null,
    version: Number(row.version),
    shareEmails: row.ownerid === viewerId ? row.shareemails : [],
  };
}

function mapSyncItem(row: SyncItemRecord): SyncItem {
  return {
    id: row.id,
    listId: row.listid,
    name: row.name,
    normalizedName: row.normalizedname,
    categoryKey: row.categorykey,
    status: row.status,
    createdAt: row.createdat.toISOString(),
    updatedAt: row.updatedat.toISOString(),
    completedAt: row.completedat ? row.completedat.toISOString() : null,
    deleted: row.deletedat !== null,
    version: Number(row.version),
  };
}

/**
 * An idle pooled connection that Postgres drops (restart, failover) makes the pool emit "error"; unhandled, that
 * kills the process. The pool replaces the connection on the next query, so logging is enough.
 */
export function watchIdleClientErrors(pool: pg.Pool) {
  pool.on("error", (error) => {
    console.error("idle Postgres connection lost; the pool will reconnect", error.message);
  });
}

function hashToken(token: string) {
  return createHash("sha256").update(token).digest("hex");
}

function now(): string {
  return new Date().toISOString();
}

function createCode(length = 8): string {
  return randomBytes(length).toString("hex").slice(0, length).toUpperCase();
}

function toIsoString(value: string | Date | null): string | null {
  if (value === null) {
    return null;
  }
  return value instanceof Date ? value.toISOString() : value;
}

function normalizeEmail(email: string) {
  return email.trim().toLowerCase();
}

function uniqueEmails(emails: string[]) {
  return [...new Set(emails.map(normalizeEmail).filter(Boolean))].sort();
}

function mapUser(row: UserRecord): SessionPayload["user"] {
  return {
    id: row.id,
    email: row.email,
    displayName: row.displayname,
  };
}

export class AppStore {
  private readonly db: pg.Pool;
  private readonly ownsDb: boolean;

  constructor(options: { connectionString: string } | { db: pg.Pool }) {
    if ("db" in options) {
      this.db = options.db;
      this.ownsDb = false;
      return;
    }
    this.db = new pg.Pool({ connectionString: options.connectionString });
    this.ownsDb = true;
    watchIdleClientErrors(this.db);
  }

  private async write<T>(work: (db: Queryable) => Promise<T>): Promise<T> {
    const client = await this.db.connect();
    try {
      await client.query("BEGIN");
      await client.query("SELECT pg_advisory_xact_lock($1)", [WRITE_LOCK]);
      const result = await work(client);
      await client.query("COMMIT");
      return result;
    } catch (error) {
      await client.query("ROLLBACK");
      throw error;
    } finally {
      client.release();
    }
  }

  async initialize() {
    await runMigrations(this.db);
  }

  async close() {
    if (this.ownsDb) {
      await this.db.end();
    }
  }

  async resetForTests() {
    await this.db.query(
      "TRUNCATE TABLE sessions, list_item_history, user_item_history, items, list_shares, default_shares, shopping_lists, magic_codes, users RESTART IDENTITY CASCADE",
    );
  }

  async requestMagicCode(email: string, displayName?: string) {
    const normalizedEmail = normalizeEmail(email);
    const existingUser = await this.db.query<{ id: number }>("SELECT id FROM users WHERE email = $1", [normalizedEmail]);
    if (existingUser.rows.length === 0 && displayName) {
      const userResult = await this.db.query<{ id: number }>(
        "INSERT INTO users (email, display_name, created_at) VALUES ($1, $2, $3) RETURNING id",
        [normalizedEmail, displayName.trim(), now()],
      );
      await this.ensureDefaultList(userResult.rows[0].id);
    }

    const code = createCode(6);
    await this.db.query("INSERT INTO magic_codes (email, code, created_at) VALUES ($1, $2, $3)", [
      normalizedEmail,
      code,
      now(),
    ]);
    return code;
  }

  async verifyMagicCode(email: string, code: string): Promise<{ token: string; session: SessionPayload } | null> {
    const normalizedEmail = normalizeEmail(email);
    const latest = await this.db.query<{ code: string }>(
      "SELECT code FROM magic_codes WHERE email = $1 ORDER BY id DESC LIMIT 1",
      [normalizedEmail],
    );

    if (latest.rows[0]?.code !== code) {
      return null;
    }

    let userResult = await this.db.query<UserRecord>(
      "SELECT id, email, display_name AS displayName FROM users WHERE email = $1",
      [normalizedEmail],
    );

    if (userResult.rows.length === 0) {
      const name = normalizedEmail.split("@")[0];
      userResult = await this.db.query<UserRecord>(
        "INSERT INTO users (email, display_name, created_at) VALUES ($1, $2, $3) RETURNING id, email, display_name AS displayName",
        [normalizedEmail, name, now()],
      );
      await this.ensureDefaultList(userResult.rows[0].id);
    }

    const user = mapUser(userResult.rows[0]);
    const token = await this.createSession(user.id);

    return {
      token,
      session: await this.getSessionPayload(user.id),
    };
  }

  async devLogin(email: string, displayName?: string): Promise<{ token: string; session: SessionPayload }> {
    const normalizedEmail = normalizeEmail(email);

    let userResult = await this.db.query<UserRecord>(
      "SELECT id, email, display_name AS displayName FROM users WHERE email = $1",
      [normalizedEmail],
    );

    if (userResult.rows.length === 0) {
      const name = (displayName?.trim() || normalizedEmail.split("@")[0]);
      userResult = await this.db.query<UserRecord>(
        "INSERT INTO users (email, display_name, created_at) VALUES ($1, $2, $3) RETURNING id, email, display_name AS displayName",
        [normalizedEmail, name, now()],
      );
      await this.ensureDefaultList(userResult.rows[0].id);
    } else if (displayName && displayName.trim()) {
      // Optionally update display name if provided on subsequent dev logins
      await this.db.query(
        "UPDATE users SET display_name = $1 WHERE email = $2 AND display_name <> $1",
        [displayName.trim(), normalizedEmail],
      );
      userResult = await this.db.query<UserRecord>(
        "SELECT id, email, display_name AS displayName FROM users WHERE email = $1",
        [normalizedEmail],
      );
    }

    const user = mapUser(userResult.rows[0]);
    const token = await this.createSession(user.id);

    return {
      token,
      session: await this.getSessionPayload(user.id),
    };
  }

  private async createSession(userId: number) {
    const token = randomBytes(24).toString("hex");
    await this.db.query("INSERT INTO sessions (token_hash, user_id, expires_at) VALUES ($1, $2, $3)", [
      hashToken(token),
      userId,
      new Date(Date.now() + SESSION_TTL_MS).toISOString(),
    ]);
    return token;
  }

  /** The session's user, sliding its expiry forward; null for an unknown or expired token (which is removed). */
  async getUserIdFromToken(token: string | undefined): Promise<number | null> {
    if (!token) return null;
    const tokenHash = hashToken(token);
    const result = await this.db.query<{ user_id: number }>(
      "UPDATE sessions SET expires_at = $2 WHERE token_hash = $1 AND expires_at > now() RETURNING user_id",
      [tokenHash, new Date(Date.now() + SESSION_TTL_MS).toISOString()],
    );
    if (result.rows[0]) {
      return result.rows[0].user_id;
    }
    await this.db.query("DELETE FROM sessions WHERE token_hash = $1", [tokenHash]);
    return null;
  }

  async getSessionPayload(userId: number): Promise<SessionPayload> {
    const userResult = await this.db.query<UserRecord>(
      "SELECT id, email, display_name AS displayName FROM users WHERE id = $1",
      [userId],
    );
    return {
      user: mapUser(userResult.rows[0]),
      defaultShareEmails: await this.getDefaultShareEmails(userId),
    };
  }

  async ensureDefaultList(userId: number) {
    const existing = await this.db.query<{ id: string }>(
      "SELECT id FROM shopping_lists WHERE owner_id = $1 AND deleted_at IS NULL LIMIT 1",
      [userId],
    );
    if (existing.rows[0]) {
      return existing.rows[0].id;
    }
    return this.createList(userId, randomUUID(), "Groceries");
  }

  async getDefaultShareEmails(userId: number) {
    const result = await this.db.query<{ email: string }>(
      "SELECT email FROM default_shares WHERE user_id = $1 ORDER BY email",
      [userId],
    );
    return result.rows.map((row) => row.email);
  }

  async updateDefaultShareEmails(userId: number, emails: string[]) {
    const normalizedEmails = uniqueEmails(emails);
    await this.db.query("DELETE FROM default_shares WHERE user_id = $1", [userId]);
    for (const email of normalizedEmails) {
      await this.db.query("INSERT INTO default_shares (user_id, email, created_at) VALUES ($1, $2, $3)", [
        userId,
        email,
        now(),
      ]);
    }
    return { emails: normalizedEmails };
  }

  resolveCategory(name: string) {
    return inferDefaultCategory(name);
  }

  /** A list made online (the PWA): shared with the owner's default sharing as it is now. */
  async createList(userId: number, listId: string, name: string) {
    return this.write(async (db) => {
      const shares = await db.query<{ email: string }>("SELECT email FROM default_shares WHERE user_id = $1", [userId]);
      return this.insertList(db, userId, listId, name, now(), shares.rows.map((row) => row.email));
    });
  }

  /** Creates the list shared with `shareEmails`. A repeated id is a no-op (the client retried). */
  private async insertList(db: Queryable, userId: number, listId: string, name: string, createdAt: string, shareEmails: string[]) {
    const inserted = await db.query(
      "INSERT INTO shopping_lists (id, owner_id, name, created_at) VALUES ($1, $2, $3, $4) ON CONFLICT (id) DO NOTHING",
      [listId, userId, name.trim(), createdAt],
    );
    if (inserted.rowCount === 0) {
      return listId;
    }
    for (const email of new Set(shareEmails.map((value) => value.trim().toLowerCase()))) {
      await db.query("INSERT INTO list_shares (list_id, email, created_at) VALUES ($1, $2, $3)", [listId, email, createdAt]);
    }
    return listId;
  }

  async deleteList(userId: number, listId: string) {
    await this.write(async (db) => {
      const result = await db.query<{ id: string }>(
        "UPDATE shopping_lists SET deleted_at = $3 WHERE id = $1 AND owner_id = $2 AND deleted_at IS NULL RETURNING id",
        [listId, userId, now()],
      );
      if (!result.rows[0]) {
        throw new Error("Forbidden");
      }
      // The list stays as a tombstone (with its shares, so members' changes feeds report it); its items go.
      await db.query("DELETE FROM items WHERE list_id = $1", [listId]);
      await db.query("DELETE FROM list_item_history WHERE list_id = $1", [listId]);
    });
  }

  async ensureListAccess(userId: number, listId: string, db: Queryable = this.db) {
    const result = await db.query<{
      id: string;
      ownerid: number;
      ownername: string;
      name: string;
      createdat: string;
    }>(
      `
        SELECT shopping_lists.id,
               shopping_lists.owner_id AS ownerId,
               owner.display_name AS ownerName,
               shopping_lists.name,
               shopping_lists.created_at AS createdAt
        FROM shopping_lists
        JOIN users owner ON owner.id = shopping_lists.owner_id
        JOIN users viewer ON viewer.id = $2
        WHERE shopping_lists.id = $1
          AND shopping_lists.deleted_at IS NULL
          AND (shopping_lists.owner_id = viewer.id
               OR EXISTS (SELECT 1 FROM list_shares WHERE list_shares.list_id = shopping_lists.id AND list_shares.email = viewer.email))
      `,
      [listId, userId],
    );
    const list = result.rows[0];
    if (!list) {
      throw new Error("Forbidden");
    }
    return {
      id: list.id,
      ownerId: list.ownerid,
      ownerName: list.ownername,
      name: list.name,
      createdAt: toIsoString(list.createdat)!,
    };
  }

  /**
   * Adds an item (the PWA). A list holds one item per name: when the name is there already, that item is used (put
   * back to buy if it was checked) and the request's id is kept as a tombstone, so a retried request finds it and
   * changes nothing, even after someone checked the item again meanwhile.
   */
  async addListItem(userId: number, listId: string, itemId: string, name: string) {
    return this.write(async (db) => {
      await this.ensureListAccess(userId, listId, db);
      const timestamp = now();
      const trimmed = name.trim();
      const normalized = normalizeItemName(trimmed);
      const retried = await db.query("SELECT 1 FROM items WHERE id = $1", [itemId]);
      if (retried.rowCount) {
        return (await this.namesake(db, listId, normalized))?.id ?? itemId;
      }
      await this.recordItemHistory(db, userId, listId, trimmed, timestamp);
      const existing = await this.namesake(db, listId, normalized);
      if (existing) {
        if (existing.status === "completed") {
          await db.query("UPDATE items SET status = 'active', completed_at = NULL, name = $2, updated_at = $3 WHERE id = $1", [
            existing.id,
            trimmed,
            timestamp,
          ]);
        }
        await this.insertItemRow(db, {
          id: itemId, listId, name: trimmed, status: "active", createdAt: timestamp, updatedAt: timestamp, completedAt: null,
          deletedAt: timestamp, mergedInto: existing.id,
        });
        return existing.id;
      }
      await this.insertItemRow(db, {
        id: itemId, listId, name: trimmed, status: "active", createdAt: timestamp, updatedAt: timestamp, completedAt: null,
        deletedAt: null, mergedInto: null,
      });
      return itemId;
    });
  }

  /** The list's live item with this name: the one to buy if there is one, else the most recently changed. */
  private async namesake(db: Queryable, listId: string, normalized: string) {
    const found = await db.query<{ id: string; status: "active" | "completed"; updated_at: Date | string }>(
      `
        SELECT id, status, updated_at FROM items
        WHERE list_id = $1 AND normalized_name = $2 AND deleted_at IS NULL
        ORDER BY (status = 'active') DESC, updated_at DESC
        LIMIT 1
      `,
      [listId, normalized],
    );
    const row = found.rows[0];
    return row ? { id: row.id, status: row.status, updatedAt: new Date(row.updated_at).getTime() } : null;
  }

  private async insertItemRow(
    db: Queryable,
    row: {
      id: string; listId: string; name: string; status: "active" | "completed"; createdAt: string; updatedAt: string;
      completedAt: string | null; deletedAt: string | null; mergedInto: string | null;
    },
  ) {
    await db.query(
      `
        INSERT INTO items (id, list_id, name, normalized_name, category_key, status, created_at, updated_at, completed_at, deleted_at, merged_into)
        VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)
        ON CONFLICT (id) DO NOTHING
      `,
      [
        row.id, row.listId, row.name, normalizeItemName(row.name), this.resolveCategory(row.name), row.status, row.createdAt,
        row.updatedAt, row.completedAt, row.deletedAt, row.mergedInto,
      ],
    );
  }

  private async recordItemHistory(db: Queryable, userId: number, listId: string, name: string, timestamp: string) {
    const displayName = name.trim();
    const normalized = normalizeItemName(displayName);
    if (!normalized) return;

    await db.query(
      `
        INSERT INTO user_item_history (user_id, normalized_name, display_name, use_count, last_used_at)
        VALUES ($1, $2, $3, 1, $4)
        ON CONFLICT (user_id, normalized_name)
        DO UPDATE SET display_name = EXCLUDED.display_name,
                      use_count = user_item_history.use_count + 1,
                      last_used_at = EXCLUDED.last_used_at
      `,
      [userId, normalized, displayName, timestamp],
    );
    await db.query(
      `
        INSERT INTO list_item_history (list_id, normalized_name, display_name, use_count, last_used_at)
        VALUES ($1, $2, $3, 1, $4)
        ON CONFLICT (list_id, normalized_name)
        DO UPDATE SET display_name = EXCLUDED.display_name,
                      use_count = list_item_history.use_count + 1,
                      last_used_at = EXCLUDED.last_used_at
      `,
      [listId, normalized, displayName, timestamp],
    );
  }

  async getItemSuggestions(userId: number, listId: string, query: string): Promise<ItemSuggestion[]> {
    await this.ensureListAccess(userId, listId);
    const normalizedQuery = normalizeItemName(query);
    const pattern = `${normalizedQuery}%`;
    const scored = new Map<string, ItemSuggestion & { score: number }>();

    const addSuggestion = (suggestion: ItemSuggestion, useCount: number, lastUsedAt: string | null) => {
      const startsWithQuery = normalizedQuery ? suggestion.normalizedName.startsWith(normalizedQuery) : true;
      const exactQuery = normalizedQuery ? suggestion.normalizedName === normalizedQuery : false;
      const sourceScore = suggestion.source === "user" ? 300 : suggestion.source === "list" ? 200 : 100;
      const recencyScore = lastUsedAt ? Math.max(0, Date.parse(lastUsedAt) / 100000000000) : 0;
      const score = sourceScore + useCount * 8 + recencyScore + (startsWithQuery ? 80 : 0) + (exactQuery ? 500 : 0);
      const existing = scored.get(suggestion.normalizedName);
      if (!existing || score > existing.score) {
        scored.set(suggestion.normalizedName, { ...suggestion, score });
      }
    };

    const userHistory = await this.db.query<HistoryRecord>(
      `
        SELECT normalized_name AS normalizedName,
               display_name AS displayName,
               use_count AS useCount,
               last_used_at AS lastUsedAt
        FROM user_item_history
        WHERE user_id = $1
          AND ($2 = '' OR normalized_name LIKE $3)
        ORDER BY use_count DESC, last_used_at DESC
        LIMIT 12
      `,
      [userId, normalizedQuery, pattern],
    );
    for (const row of userHistory.rows) {
      addSuggestion(
        { name: row.displayname, normalizedName: row.normalizedname, source: "user" },
        Number(row.usecount),
        row.lastusedat,
      );
    }

    const listHistory = await this.db.query<HistoryRecord>(
      `
        SELECT normalized_name AS normalizedName,
               display_name AS displayName,
               use_count AS useCount,
               last_used_at AS lastUsedAt
        FROM list_item_history
        WHERE list_id = $1
          AND ($2 = '' OR normalized_name LIKE $3)
        ORDER BY use_count DESC, last_used_at DESC
        LIMIT 12
      `,
      [listId, normalizedQuery, pattern],
    );
    for (const row of listHistory.rows) {
      addSuggestion(
        { name: row.displayname, normalizedName: row.normalizedname, source: "list" },
        Number(row.usecount),
        row.lastusedat,
      );
    }

    for (const item of ITEM_CATALOG) {
      if (!normalizedQuery || item.normalizedName.startsWith(normalizedQuery)) {
        addSuggestion({ name: item.name, normalizedName: item.normalizedName, source: "catalog" }, 1, null);
      }
    }

    return [...scored.values()]
      .sort((left, right) => right.score - left.score || left.name.localeCompare(right.name))
      .slice(0, 8)
      .map(({ score: _score, ...suggestion }) => suggestion);
  }

  /** Returns the item's list id, for live-update broadcasts. */
  async updateItem(userId: number, itemId: string, patch: { name?: string; status?: "active" | "completed" }) {
    return this.write(async (db) => {
      const itemResult = await db.query<ItemRecord>(
        "SELECT id, list_id AS listId, name, status, completed_at AS completedAt FROM items WHERE id = $1 AND deleted_at IS NULL",
        [itemId],
      );
      const item = itemResult.rows[0];
      if (!item) {
        throw new Error("Item not found");
      }
      await this.ensureListAccess(userId, item.listid, db);

      const nextName = patch.name?.trim() || item.name;
      const nextStatus = patch.status ?? item.status;
      const completedAt = nextStatus === "completed" ? toIsoString(item.completedat) ?? now() : null;
      await db.query(
        `
          UPDATE items
          SET name = $1, normalized_name = $2, category_key = $3, status = $4, updated_at = $5, completed_at = $6
          WHERE id = $7
        `,
        [nextName, normalizeItemName(nextName), this.resolveCategory(nextName), nextStatus, now(), completedAt, itemId],
      );
      return item.listid;
    });
  }

  async getListSummaries(userId: number): Promise<ShoppingListSummary[]> {
    const userResult = await this.db.query<{ email: string }>("SELECT email FROM users WHERE id = $1", [userId]);
    const email = userResult.rows[0]?.email;
    const result = await this.db.query<{
      id: string;
      ownerid: number;
      ownername: string;
      name: string;
      createdat: string;
      activecount: string | number;
      completedcount: string | number;
      shared: boolean;
    }>(
      `
        SELECT shopping_lists.id,
               shopping_lists.owner_id AS ownerId,
               users.display_name AS ownerName,
               shopping_lists.name,
               shopping_lists.created_at AS createdAt,
               COUNT(items.id) FILTER (WHERE items.status = 'active') AS activeCount,
               COUNT(items.id) FILTER (WHERE items.status = 'completed') AS completedCount,
               shopping_lists.owner_id <> $1 AS shared
        FROM shopping_lists
        JOIN users ON users.id = shopping_lists.owner_id
        LEFT JOIN items ON items.list_id = shopping_lists.id AND items.deleted_at IS NULL
        WHERE shopping_lists.deleted_at IS NULL
          AND (shopping_lists.owner_id = $1
               OR EXISTS (SELECT 1 FROM list_shares WHERE list_shares.list_id = shopping_lists.id AND list_shares.email = $2))
        GROUP BY shopping_lists.id, shopping_lists.owner_id, users.display_name, shopping_lists.name, shopping_lists.created_at
        ORDER BY shopping_lists.name
      `,
      [userId, email],
    );

    return result.rows.map((row) => ({
      id: row.id,
      ownerId: row.ownerid,
      ownerName: row.ownername,
      name: row.name,
      createdAt: toIsoString(row.createdat)!,
      activeCount: Number(row.activecount),
      completedCount: Number(row.completedcount),
      shared: row.shared,
    }));
  }

  /**
   * Applies a device's pending changes (docs/native-app-plan.md, "Sync protocol") and answers with the server's
   * current row for every pushed id, or `{ id, gone: true }` when the account can't see it.
   */
  async pushChanges(userId: number, push: SyncPush): Promise<SyncPushResult> {
    return this.write(async (db) => {
      const serverNow = new Date();
      const clamp = (iso: string) => new Date(Math.min(Date.parse(iso), serverNow.getTime())).toISOString();
      const email = await this.userEmail(db, userId);
      const touched = new Set<string>();
      const lists: SyncPushResult["lists"] = [];
      const items: SyncPushResult["items"] = [];

      for (const list of push.lists) {
        let row = await this.syncListRow(db, list.id, userId);
        if (!row) {
          if (list.deleted) {
            lists.push({ id: list.id, gone: true });
            continue;
          }
          await this.insertList(db, userId, list.id, list.name, clamp(list.createdAt), list.shareEmails);
          touched.add(list.id);
          row = (await this.syncListRow(db, list.id, userId))!;
        } else if (!(await this.canSeeList(db, row, userId, email))) {
          lists.push({ id: list.id, gone: true });
          continue;
        } else if (list.deleted && !row.deleted && row.ownerId === userId) {
          await db.query("UPDATE shopping_lists SET deleted_at = $2 WHERE id = $1", [list.id, serverNow.toISOString()]);
          await db.query("DELETE FROM items WHERE list_id = $1", [list.id]);
          await db.query("DELETE FROM list_item_history WHERE list_id = $1", [list.id]);
          touched.add(list.id);
          row = (await this.syncListRow(db, list.id, userId))!;
        }
        lists.push(row);
      }

      for (const item of push.items) {
        const list = await this.syncListRow(db, item.listId, userId);
        if (!list || list.deleted || !(await this.canSeeList(db, list, userId, email))) {
          items.push({ id: item.id, gone: true });
          continue;
        }
        const existing = await this.syncItemRow(db, item.id);
        if (existing && existing.listId !== item.listId) {
          items.push({ id: item.id, gone: true });
          continue;
        }
        const name = item.name.trim();
        const normalized = normalizeItemName(name);
        const updatedAt = clamp(item.updatedAt);
        const completedAt = item.status === "completed" ? clamp(item.completedAt ?? item.updatedAt) : null;

        if (!existing) {
          // One item per name: a new item whose name is on the list already merges into that item and is stored as a
          // tombstone. The newer edit decides the state, so an older offline add can't undo a partner's later check,
          // and two offline check-offs of one name leave one checked item.
          const same = await this.namesake(db, item.listId, normalized);
          if (same && Date.parse(updatedAt) > same.updatedAt) {
            await db.query("UPDATE items SET status = $2, completed_at = $3, name = $4, updated_at = $5 WHERE id = $1", [
              same.id,
              item.status,
              completedAt,
              name,
              updatedAt,
            ]);
          }
          await this.insertItemRow(db, {
            id: item.id, listId: item.listId, name, status: item.status, createdAt: clamp(item.createdAt), updatedAt, completedAt,
            deletedAt: same ? serverNow.toISOString() : null, mergedInto: same?.id ?? null,
          });
          await this.recordItemHistory(db, userId, item.listId, name, updatedAt);
          touched.add(item.listId);
        } else if (await this.isReplay(db, item.id, push.deviceId, item.rev)) {
          // An edit this device already sent (a lost answer, a retry): nothing changes, whoever edited the item since
          // and whatever the device clock says.
        } else if (existing.deleted) {
          // An id that merged into another item: a newer edit under it (its device never heard of the merge) checks or
          // re-adds the surviving item (its name stays); an older edit changes nothing.
          const merged = await db.query<{ merged_into: string | null }>("SELECT merged_into FROM items WHERE id = $1", [item.id]);
          const target = merged.rows[0]?.merged_into;
          const survivor = target ? await this.syncItemRow(db, target) : null;
          if (survivor && !survivor.deleted && Date.parse(updatedAt) > Date.parse(survivor.updatedAt)) {
            await db.query("UPDATE items SET status = $2, completed_at = $3, updated_at = $4 WHERE id = $1", [
              survivor.id,
              item.status,
              completedAt,
              updatedAt,
            ]);
            touched.add(item.listId);
          }
        } else if (Date.parse(updatedAt) > Date.parse(existing.updatedAt)) {
          // Last edit wins, by edit time.
          await db.query(
            `
              UPDATE items
              SET name = $2, normalized_name = $3, category_key = $4, status = $5, updated_at = $6, completed_at = $7
              WHERE id = $1
            `,
            [item.id, name, normalized, this.resolveCategory(name), item.status, updatedAt, completedAt],
          );
          touched.add(item.listId);
        }
        await this.recordPush(db, item.id, push.deviceId, item.rev);
        items.push((await this.syncItemRow(db, item.id))!);
      }

      return { lists, items, touchedListIds: [...touched] };
    });
  }

  /** Lists and items the account can see whose version is above `since`, oldest first. */
  async getChanges(userId: number, since: number, limit: number): Promise<SyncChanges> {
    // Lists and items from one snapshot: read separately, a new list and its first item committed between the two reads
    // could deliver the item, move the cursor past the list, and never deliver the list.
    const client = await this.db.connect();
    try {
      await client.query("BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY");
      const changes = await this.readChanges(client, userId, since, limit);
      await client.query("COMMIT");
      return changes;
    } catch (error) {
      await client.query("ROLLBACK");
      throw error;
    } finally {
      client.release();
    }
  }

  private async readChanges(db: Queryable, userId: number, since: number, limit: number): Promise<SyncChanges> {
    const email = await this.userEmail(db, userId);
    const access = `(shopping_lists.owner_id = $1
      OR EXISTS (SELECT 1 FROM list_shares WHERE list_shares.list_id = shopping_lists.id AND list_shares.email = $2))`;
    const listRows = await db.query<SyncListRecord>(
      `${SYNC_LIST_SELECT} WHERE shopping_lists.version > $3 AND ${access} ORDER BY shopping_lists.version LIMIT $4`,
      [userId, email, since, limit + 1],
    );
    const itemRows = await db.query<SyncItemRecord>(
      `${SYNC_ITEM_SELECT} JOIN shopping_lists ON shopping_lists.id = items.list_id
       WHERE items.version > $3 AND ${access} ORDER BY items.version LIMIT $4`,
      [userId, email, since, limit + 1],
    );
    const merged = [
      ...listRows.rows.map((row) => ({ kind: "list" as const, row: mapSyncList(row, userId) })),
      ...itemRows.rows.map((row) => ({ kind: "item" as const, row: mapSyncItem(row) })),
    ].sort((left, right) => left.row.version - right.row.version);
    const page = merged.slice(0, limit);
    return {
      cursor: page.length ? page[page.length - 1].row.version : since,
      hasMore: merged.length > limit,
      lists: page.filter((entry) => entry.kind === "list").map((entry) => entry.row as SyncList),
      items: page.filter((entry) => entry.kind === "item").map((entry) => entry.row as SyncItem),
    };
  }

  /** The owner and every member of a list (tombstoned lists included), for live-update fan-out. */
  async getListMemberIds(listId: string): Promise<number[]> {
    const result = await this.db.query<{ id: number }>(
      `
        SELECT shopping_lists.owner_id AS id FROM shopping_lists WHERE shopping_lists.id = $1
        UNION
        SELECT users.id FROM list_shares JOIN users ON users.email = list_shares.email WHERE list_shares.list_id = $1
      `,
      [listId],
    );
    return result.rows.map((row) => row.id);
  }

  private async userEmail(db: Queryable, userId: number) {
    const result = await db.query<{ email: string }>("SELECT email FROM users WHERE id = $1", [userId]);
    return result.rows[0]?.email ?? "";
  }

  private async canSeeList(db: Queryable, list: SyncList, userId: number, email: string) {
    if (list.ownerId === userId) return true;
    const share = await db.query("SELECT 1 FROM list_shares WHERE list_id = $1 AND email = $2", [list.id, email]);
    return (share.rowCount ?? 0) > 0;
  }

  private async syncListRow(db: Queryable, listId: string, viewerId: number): Promise<SyncList | null> {
    const result = await db.query<SyncListRecord>(`${SYNC_LIST_SELECT} WHERE shopping_lists.id = $1`, [listId]);
    return result.rows[0] ? mapSyncList(result.rows[0], viewerId) : null;
  }

  /** Whether this device already sent this edit of the item, or a later one (item_pushes, migration 007). */
  private async isReplay(db: Queryable, itemId: string, deviceId: string, rev: number) {
    const row = await db.query<{ rev: string }>("SELECT rev FROM item_pushes WHERE item_id = $1 AND device_id = $2", [itemId, deviceId]);
    return row.rows[0] !== undefined && rev <= Number(row.rows[0].rev);
  }

  private async recordPush(db: Queryable, itemId: string, deviceId: string, rev: number) {
    await db.query(
      `
        INSERT INTO item_pushes (item_id, device_id, rev) VALUES ($1, $2, $3)
        ON CONFLICT (item_id, device_id) DO UPDATE SET rev = GREATEST(item_pushes.rev, EXCLUDED.rev)
      `,
      [itemId, deviceId, rev],
    );
  }

  private async syncItemRow(db: Queryable, itemId: string): Promise<SyncItem | null> {
    const result = await db.query<SyncItemRecord>(`${SYNC_ITEM_SELECT} WHERE items.id = $1`, [itemId]);
    return result.rows[0] ? mapSyncItem(result.rows[0]) : null;
  }

  async getListState(userId: number, listId: string): Promise<ShoppingListState> {
    const list = await this.ensureListAccess(userId, listId);
    const categoryMap = new Map<string, number>(DEFAULT_CATEGORIES.map((category) => [category.key, category.sortOrder]));
    const categoryLabels = new Map<string, string>(DEFAULT_CATEGORIES.map((category) => [category.key, category.label]));
    const rowsResult = await this.db.query<{
      id: string;
      listid: string;
      name: string;
      normalizedname: string;
      categorykey: string;
      status: "active" | "completed";
      createdat: string;
      updatedat: string;
      completedat: string | null;
    }>(
      `
        SELECT id,
               list_id AS listId,
               name,
               normalized_name AS normalizedName,
               category_key AS categoryKey,
               status,
               created_at AS createdAt,
               updated_at AS updatedAt,
               completed_at AS completedAt
        FROM items
        WHERE list_id = $1 AND deleted_at IS NULL
      `,
      [listId],
    );

    const rows = rowsResult.rows.map((item) => ({
      id: item.id,
      listId: item.listid,
      name: item.name,
      normalizedName: item.normalizedname,
      categoryKey: item.categorykey,
      categoryLabel: categoryLabels.get(item.categorykey) ?? "Other",
      status: item.status,
      createdAt: toIsoString(item.createdat)!,
      updatedAt: toIsoString(item.updatedat)!,
      completedAt: toIsoString(item.completedat),
    }));

    return {
      list,
      categories: DEFAULT_CATEGORIES,
      activeItems: sortCategories(
        rows.filter((item) => item.status === "active"),
        categoryMap,
      ),
      completedItems: sortCategories(
        rows.filter((item) => item.status === "completed"),
        categoryMap,
      ),
    };
  }
}
