import pg from "pg";

// Unit tests run on the local Docker Postgres (`npm run db:up`), never on a fake: the sync code relies on
// advisory locks, gen_random_uuid() and real migrations. Each test gets a freshly created database.
const ADMIN_URL = process.env.TEST_ADMIN_DATABASE_URL ?? "postgresql://shopping:shopping@127.0.0.1:54329/postgres";

export async function freshDatabase(name: string): Promise<pg.Pool> {
  if (!/^[a-z_][a-z0-9_]*$/.test(name)) throw new Error(`Bad test database name: ${name}`);
  const admin = new pg.Client({ connectionString: ADMIN_URL });
  await admin.connect();
  try {
    await admin.query(`DROP DATABASE IF EXISTS ${name} WITH (FORCE)`);
    await admin.query(`CREATE DATABASE ${name}`);
  } finally {
    await admin.end();
  }
  const url = new URL(ADMIN_URL);
  url.pathname = `/${name}`;
  return new pg.Pool({ connectionString: url.toString() });
}
