import { inferDefaultCategory, normalizeItemName } from "../../src/lib/categories.js";
import { respellDictionary, spellItemName, type DictionaryEntry } from "../../src/lib/itemSpelling.js";

type Queryable = { query<Result = unknown>(text: string, values?: unknown[]): Promise<{ rows: Result[] }> };

type ItemRow = {
  id: string;
  list_id: string;
  name: string;
  normalized_name: string;
  category_key: string;
  status: "active" | "completed";
  updated_at: Date;
  deleted_at: Date | null;
};

type HistoryRow = { owner: string; normalized_name: string; display_name: string; use_count: number; last_used_at: Date };

/**
 * Puts every stored item name in the dictionary's spelling (spellItemName: "Maka" → "Mąka", "Cukeir" → "Cukier"), as
 * the server now writes every new one. Only rows whose name changes are written, so running it again changes nothing.
 *
 * - items: name, normalized_name and category_key follow the spelling; updated_at stays (a respelling is no one's
 *   edit), the version trigger stamps the row so devices sync the new name. When live items on one list now share a
 *   name ("Maka" and "Mąka"), they become one item, as the server's one-item-per-name rule keeps them on every add:
 *   items have no quantity to add up, and two rows of one name would leave the second unreachable by name. The item
 *   kept is the one the server would find for that name (to buy before checked, then the most recently changed); the
 *   others become tombstones merged into it (merged_into, migration 006), so a device still holding one of them sends
 *   its later edits to the kept item.
 * - user_item_history, list_item_history: each user's and each list's entries are respelled and merged like the
 *   Android dictionary (respellDictionary: the higher use count, the latest use, an entry already spelled so keeps its
 *   display name).
 */
export async function respellItemNames(db: Queryable) {
  await respellItems(db);
  await respellHistory(db, "user_item_history", "user_id");
  await respellHistory(db, "list_item_history", "list_id");
}

async function respellItems(db: Queryable) {
  const { rows } = await db.query<ItemRow>(
    "SELECT id, list_id, name, normalized_name, category_key, status, updated_at, deleted_at FROM items",
  );
  const respelled = rows.map((row) => {
    const name = spellItemName(row.name);
    return { row, name, normalized: normalizeItemName(name) };
  });

  const merged = new Map<string, string>(); // item id → the item it merges into
  const byName = new Map<string, typeof respelled>();
  for (const entry of respelled) {
    if (entry.row.deleted_at) continue;
    const key = `${entry.row.list_id}\u0000${entry.normalized}`;
    byName.set(key, [...(byName.get(key) ?? []), entry]);
  }
  for (const group of byName.values()) {
    if (group.length < 2) continue;
    const [kept, ...others] = [...group].sort(
      (left, right) =>
        Number(right.row.status === "active") - Number(left.row.status === "active") ||
        right.row.updated_at.getTime() - left.row.updated_at.getTime() ||
        left.row.id.localeCompare(right.row.id),
    );
    for (const other of others) merged.set(other.row.id, kept.row.id);
  }

  for (const { row, name, normalized } of respelled) {
    const category = name === row.name ? row.category_key : inferDefaultCategory(name);
    const into = merged.get(row.id);
    if (into) {
      await db.query(
        "UPDATE items SET name = $2, normalized_name = $3, category_key = $4, deleted_at = NOW(), merged_into = $5 WHERE id = $1",
        [row.id, name, normalized, category, into],
      );
    } else if (name !== row.name || normalized !== row.normalized_name) {
      await db.query("UPDATE items SET name = $2, normalized_name = $3, category_key = $4 WHERE id = $1", [
        row.id,
        name,
        normalized,
        category,
      ]);
    }
  }
}

async function respellHistory(db: Queryable, table: "user_item_history" | "list_item_history", ownerColumn: "user_id" | "list_id") {
  const { rows } = await db.query<HistoryRow>(
    `SELECT ${ownerColumn}::text AS owner, normalized_name, display_name, use_count, last_used_at FROM ${table}`,
  );
  const byOwner = new Map<string, HistoryRow[]>();
  for (const row of rows) byOwner.set(row.owner, [...(byOwner.get(row.owner) ?? []), row]);

  for (const [owner, entries] of byOwner) {
    const before: DictionaryEntry[] = entries.map((row) => ({
      name: row.display_name,
      normalizedName: row.normalized_name,
      useCount: Number(row.use_count),
      lastUsedAt: row.last_used_at.toISOString(),
    }));
    const after = respellDictionary(before);
    const same = (left: DictionaryEntry, right: DictionaryEntry) =>
      left.name === right.name && left.normalizedName === right.normalizedName && left.useCount === right.useCount &&
      left.lastUsedAt === right.lastUsedAt;
    const keep = new Set(after.map((entry) => entry.normalizedName));
    for (const entry of before) {
      if (!keep.has(entry.normalizedName)) {
        await db.query(`DELETE FROM ${table} WHERE ${ownerColumn}::text = $1 AND normalized_name = $2`, [owner, entry.normalizedName]);
      }
    }
    for (const entry of after) {
      if (before.some((earlier) => same(earlier, entry))) continue;
      await db.query(
        `
          INSERT INTO ${table} (${ownerColumn}, normalized_name, display_name, use_count, last_used_at)
          VALUES ($1, $2, $3, $4, $5)
          ON CONFLICT (${ownerColumn}, normalized_name)
          DO UPDATE SET display_name = EXCLUDED.display_name, use_count = EXCLUDED.use_count, last_used_at = EXCLUDED.last_used_at
        `,
        [owner, entry.normalizedName, entry.name, entry.useCount, entry.lastUsedAt],
      );
    }
  }
}
