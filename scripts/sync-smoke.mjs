// Smoke test of the sync API through the real server: node scripts/sync-smoke.mjs [apiUrl]
// Local stack only (uses /api/test/login, which production refuses).
import { randomUUID } from "node:crypto";
import WebSocket from "ws";

const api = process.argv[2] ?? "http://127.0.0.1:4000";
if (!/^http:\/\/(127\.0\.0\.1|localhost)(:\d+)?$/.test(api)) throw new Error(`Local stack only, got ${api}`);

async function call(path, { token, method = "GET", body } = {}) {
  const response = await fetch(api + path, {
    method,
    headers: { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await response.text();
  if (!response.ok) throw new Error(`${method} ${path} -> ${response.status} ${text}`);
  return text ? JSON.parse(text) : undefined;
}

const tag = Date.now();
const owner = await call("/api/test/login", { method: "POST", body: { email: `owner${tag}@example.com`, displayName: "Owner" } });
const wifeEmail = `wife${tag}@example.com`;
await call("/api/share-settings", { token: owner.token, method: "PUT", body: { emails: [wifeEmail] } });
const wife = await call("/api/test/login", { method: "POST", body: { email: wifeEmail, displayName: "Wife" } });

const socket = new WebSocket(`${api.replace("http", "ws")}/ws?token=${wife.token}`);
const messages = [];
socket.on("message", (data) => messages.push(JSON.parse(String(data))));
await new Promise((resolve, reject) => { socket.once("open", resolve); socket.once("error", reject); });

const listId = randomUUID();
const now = new Date().toISOString();
const answer = await call("/api/sync/push", {
  token: owner.token,
  method: "POST",
  body: {
    deviceId: randomUUID(),
    lists: [{ id: listId, name: "Smoke", createdAt: now, deleted: false, shareEmails: [wifeEmail] }],
    items: [{ id: randomUUID(), listId, name: "Jabłka", status: "active", createdAt: now, updatedAt: now, completedAt: null, rev: 1 }],
  },
});
console.log("push answer:", JSON.stringify(answer));

const deadline = Date.now() + 3000;
while (!messages.some((message) => message.listId === listId) && Date.now() < deadline) await new Promise((r) => setTimeout(r, 50));
console.log("wife's account-wide socket got:", JSON.stringify(messages));
if (!messages.some((message) => message.type === "list-updated" && message.listId === listId)) throw new Error("no live update");

const changes = await call(`/api/sync/changes?since=0&limit=500`, { token: wife.token });
console.log("wife's changes:", changes.lists.map((l) => l.name), changes.items.map((i) => i.name), "cursor", changes.cursor);
if (!changes.items.some((entry) => entry.name === "Jabłka")) throw new Error("item missing from feed");

const bad = await fetch(`${api}/api/sync/changes?since=-1&limit=500`, { headers: { Authorization: `Bearer ${wife.token}` } });
const unauth = await fetch(`${api}/api/sync/changes?since=0&limit=500`);
console.log("since=-1 ->", bad.status, "| no token ->", unauth.status);
if (bad.status !== 400 || unauth.status !== 401) throw new Error("bad status codes");
socket.close();
console.log("SYNC SMOKE OK");
