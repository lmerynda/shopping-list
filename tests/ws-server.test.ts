// @vitest-environment node
// Drives the real server process (server/index.ts) on a fresh local database: a malformed WebSocket frame
// must not take the API down, and a normal client must still get live updates afterwards.
import { afterAll, beforeAll, expect, test } from "vitest";
import { spawn, type ChildProcess } from "node:child_process";
import { randomUUID } from "node:crypto";
import { createServer, connect } from "node:net";
import WebSocket from "ws";
import { freshDatabase } from "./pg";

let server: ChildProcess;
let api: string;
let output = "";
let exitCode: number | null | undefined;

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

async function call(path: string, { token, method = "GET", body }: { token?: string; method?: string; body?: unknown } = {}) {
  const response = await fetch(api + path, {
    method,
    headers: { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  expect(response.status, `${method} ${path}`).toBeLessThan(300);
  return response.json();
}

/** Upgrades a raw TCP socket on /ws (with no token) and sends `frame`, which a WebSocket library would refuse to build. */
async function sendRawFrame(port: number, frame: Buffer) {
  const socket = connect(port, "127.0.0.1");
  await new Promise<void>((resolve, reject) => {
    socket.once("error", reject);
    socket.once("connect", () => {
      socket.write(
        "GET /ws HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
          "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n",
      );
    });
    socket.once("data", (data) => {
      expect(String(data)).toMatch(/^HTTP\/1\.1 101/);
      socket.write(frame);
      resolve();
    });
  });
  await new Promise<void>((resolve) => {
    socket.once("close", () => resolve());
    socket.once("error", () => resolve());
    setTimeout(() => {
      socket.destroy();
      resolve();
    }, 2000);
  });
}

beforeAll(async () => {
  const pool = await freshDatabase("ws_server_test");
  const databaseUrl = (pool.options as { connectionString: string }).connectionString;
  await pool.end();
  const port = await freePort();
  api = `http://127.0.0.1:${port}`;
  server = spawn(process.execPath, ["--import", "tsx", "server/index.ts", "--test-routes"], {
    env: { ...process.env, PORT: String(port), DATABASE_URL: databaseUrl, NODE_ENV: "development" },
    stdio: ["ignore", "pipe", "pipe"],
  });
  server.stdout!.on("data", (data) => (output += data));
  server.stderr!.on("data", (data) => (output += data));
  server.once("exit", (code) => (exitCode = code));
  const deadline = Date.now() + 20_000;
  while (!output.includes("server listening")) {
    if (exitCode !== undefined || Date.now() > deadline) throw new Error(`server did not start:\n${output}`);
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
}, 30_000);

afterAll(() => {
  server?.kill();
});

test("an unmasked client frame closes that socket and leaves the server running", async () => {
  const port = Number(new URL(api).port);
  // A 3-byte text frame without the mask bit: clients must mask, so ws rejects it with an error event.
  await sendRawFrame(port, Buffer.from([0x81, 0x01, 0x41]));
  await new Promise((resolve) => setTimeout(resolve, 300));
  expect(exitCode, output).toBeUndefined();
  // A masked frame with a reserved opcode, to cover a second parser error path.
  await sendRawFrame(port, Buffer.from([0x83, 0x80, 0, 0, 0, 0]));
  await new Promise((resolve) => setTimeout(resolve, 300));
  expect(exitCode, output).toBeUndefined();
  expect(await call("/health")).toEqual({ ok: true });

  const owner = await call("/api/test/login", { method: "POST", body: { email: "owner@example.com", displayName: "Owner" } });
  const socket = new WebSocket(`${api.replace("http", "ws")}/ws?token=${owner.token}`);
  const messages: { type: string; listId: string }[] = [];
  socket.on("message", (data) => messages.push(JSON.parse(String(data))));
  await new Promise((resolve, reject) => {
    socket.once("open", resolve);
    socket.once("error", reject);
  });

  const listId = randomUUID();
  const now = new Date().toISOString();
  await call("/api/sync/push", {
    token: owner.token,
    method: "POST",
    body: { deviceId: randomUUID(), lists: [{ id: listId, name: "Ąę list", createdAt: now, deleted: false, shareEmails: [] }], items: [] },
  });
  const deadline = Date.now() + 3000;
  while (!messages.some((message) => message.listId === listId) && Date.now() < deadline) {
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  socket.close();
  expect(messages).toContainEqual({ type: "list-updated", listId });
  expect(exitCode, output).toBeUndefined();
}, 20_000);
