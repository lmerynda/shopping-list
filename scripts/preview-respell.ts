// Previews migration 009_respell_item_names on a database without changing it: the migration runs with its SELECTs
// sent to the database and every write recorded instead of executed, then the writes are summed up and listed.
// Usage: DATABASE_URL=... npx tsx scripts/preview-respell.ts
import pg from "pg";
import { respellItemNames } from "../server/migrations/009_respell_item_names.js";

const url = process.env.DATABASE_URL;
if (!url) throw new Error("Set DATABASE_URL to the database to preview");

const client = new pg.Client({ connectionString: url });
await client.connect();
const writes: Array<{ text: string; values: unknown[] }> = [];
try {
  await client.query("BEGIN READ ONLY");
  await respellItemNames({
    async query<Result>(text: string, values: unknown[] = []) {
      if (/^\s*SELECT\b/i.test(text)) return client.query(text, values) as Promise<{ rows: Result[] }>;
      writes.push({ text: text.replace(/\s+/g, " ").trim(), values });
      return { rows: [] };
    },
  });
} finally {
  await client.query("ROLLBACK");
  await client.end();
}

const kind = (text: string) =>
  text.includes("merged_into") ? "items merged into another item of that name" :
  text.startsWith("UPDATE items") ? "items respelled" :
  text.startsWith("DELETE FROM user_item_history") ? "user_item_history rows merged away" :
  text.startsWith("DELETE FROM list_item_history") ? "list_item_history rows merged away" :
  text.includes("INTO user_item_history") ? "user_item_history rows written (respelled or merged)" :
  "list_item_history rows written (respelled or merged)";
const counts = new Map<string, number>();
for (const write of writes) counts.set(kind(write.text), (counts.get(kind(write.text)) ?? 0) + 1);
console.log(counts.size ? Object.fromEntries(counts) : "nothing to change");
for (const write of writes) console.log(kind(write.text), JSON.stringify(write.values));
