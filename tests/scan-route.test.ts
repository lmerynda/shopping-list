// @vitest-environment node
// POST /api/scan on the real server process with no ANTHROPIC_API_KEY (better scan is off until it has one):
// it refuses clearly and keeps serving.
import { readFileSync } from "node:fs";
import { afterAll, beforeAll, expect, test } from "vitest";
import { startServer, type ServerProcess } from "./server-process";

const photo = readFileSync(new URL("./fixtures/whiteboard-list.jpg", import.meta.url));
let server: ServerProcess;

beforeAll(async () => {
  server = await startServer("scan_route_test", { ANTHROPIC_API_KEY: "" });
}, 30_000);

afterAll(() => {
  server?.stop();
});

const scan = (token: string | undefined, body: Buffer, type = "image/jpeg") =>
  fetch(`${server.api}/api/scan`, {
    method: "POST",
    headers: { "Content-Type": type, ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: new Uint8Array(body),
  });

test("without a Claude key, a signed-in scan gets a 503 that says better scan isn't set up, and the server stays up", async () => {
  expect((await scan(undefined, photo)).status).toBe(401);

  const login = await fetch(`${server.api}/api/test/login`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email: "skaner@example.com", displayName: "Skaner Łódź" }),
  }).then((r) => r.json());

  for (const [body, type] of [[photo, "image/jpeg"], [Buffer.alloc(0), "image/jpeg"], [Buffer.from("x"), "text/plain"]] as const) {
    const response = await scan(login.token, body, type);
    expect(response.status, type).toBe(503);
    expect(await response.json()).toEqual({ error: "Better scan isn't set up on this server" });
  }

  expect(server.exitCode(), server.output()).toBeUndefined();
  expect(await fetch(`${server.api}/health`).then((r) => r.json())).toEqual({ ok: true });
  expect(server.output()).not.toMatch(/better scan failed|Error/);
}, 30_000);
