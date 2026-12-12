// @vitest-environment node
// Drives the real server process (server/index.ts) on a fresh local database: a malformed WebSocket frame
// must not take the API down, and a normal client must still get live updates afterwards.
import { afterAll, beforeAll, expect, test } from "vitest";
import { randomUUID } from "node:crypto";
import { connect } from "node:net";
import WebSocket from "ws";
import { startServer, type ServerProcess } from "./server-process";

let server: ServerProcess;
let api: string;
const output = () => server.output();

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
  server = await startServer("ws_server_test");
  api = server.api;
}, 30_000);

afterAll(() => {
  server?.stop();
});

test("an unmasked client frame closes that socket and leaves the server running", async () => {
  const port = Number(new URL(api).port);
  // A 3-byte text frame without the mask bit: clients must mask, so ws rejects it with an error event.
  await sendRawFrame(port, Buffer.from([0x81, 0x01, 0x41]));
  await new Promise((resolve) => setTimeout(resolve, 300));
  expect(server.exitCode(), output()).toBeUndefined();
  // A masked frame with a reserved opcode, to cover a second parser error path.
  await sendRawFrame(port, Buffer.from([0x83, 0x80, 0, 0, 0, 0]));
  await new Promise((resolve) => setTimeout(resolve, 300));
  expect(server.exitCode(), output()).toBeUndefined();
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
  expect(server.exitCode(), output()).toBeUndefined();
}, 20_000);
