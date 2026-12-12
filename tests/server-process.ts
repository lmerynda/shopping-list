import { spawn, type ChildProcess } from "node:child_process";
import { createServer } from "node:net";
import { freshDatabase } from "./pg";

/** The real server (server/index.ts, --test-routes) on a free port and a fresh local database. */
export type ServerProcess = {
  api: string;
  port: number;
  /** Everything the process printed so far. */
  output: () => string;
  /** Undefined while it runs. */
  exitCode: () => number | null | undefined;
  stop: () => void;
};

async function freePort() {
  return new Promise<number>((resolve, reject) => {
    const probe = createServer();
    probe.once("error", reject);
    probe.listen(0, "127.0.0.1", () => {
      const { port } = probe.address() as { port: number };
      probe.close(() => resolve(port));
    });
  });
}

export async function startServer(database: string, env: NodeJS.ProcessEnv = {}): Promise<ServerProcess> {
  const pool = await freshDatabase(database);
  const databaseUrl = (pool.options as { connectionString: string }).connectionString;
  await pool.end();
  const port = await freePort();
  let output = "";
  let exitCode: number | null | undefined;
  const child: ChildProcess = spawn(process.execPath, ["--import", "tsx", "server/index.ts", "--test-routes"], {
    env: { ...process.env, PORT: String(port), DATABASE_URL: databaseUrl, NODE_ENV: "development", ...env },
    stdio: ["ignore", "pipe", "pipe"],
  });
  child.stdout!.on("data", (data) => (output += data));
  child.stderr!.on("data", (data) => (output += data));
  child.once("exit", (code) => (exitCode = code));
  const deadline = Date.now() + 20_000;
  while (!output.includes("server listening")) {
    if (exitCode !== undefined || Date.now() > deadline) throw new Error(`server did not start:\n${output}`);
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  return { api: `http://127.0.0.1:${port}`, port, output: () => output, exitCode: () => exitCode, stop: () => child.kill() };
}
