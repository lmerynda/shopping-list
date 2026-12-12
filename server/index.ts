import express from "express";
import { createServer } from "node:http";
import { WebSocketServer } from "ws";
import { config } from "./config.js";
import { verifyGoogleIdToken } from "./google.js";
import { AppStore } from "./store.js";
import Anthropic from "@anthropic-ai/sdk";
import { createScanReader, SCAN_MAX_BYTES, SCAN_MEDIA_TYPES, ScanRefused, type ScanMediaType } from "./scan.js";
import {
  addItemSchema,
  createListSchema,
  googleSignInSchema,
  shareSettingsSchema,
  syncChangesQuerySchema,
  syncPushSchema,
  updateItemSchema,
  testSignInSchema,
} from "./schema.js";

const app = express();
const httpServer = createServer(app);
const wss = new WebSocketServer({ server: httpServer, path: "/ws" });

app.use(express.json());

function isLocalDevelopmentOrigin(origin: string | undefined) {
  if (!origin || config.nodeEnv === "production") {
    return false;
  }

  try {
    const url = new URL(origin);
    return (
      (url.protocol === "http:" || url.protocol === "https:") &&
      (url.hostname === "127.0.0.1" || url.hostname === "localhost" || url.hostname === "[::1]")
    );
  } catch {
    return false;
  }
}

app.use((req, res, next) => {
  const requestOrigin = req.header("origin");
  const isAllowedOrigin =
    !requestOrigin ||
    requestOrigin === config.clientOrigin ||
    isLocalDevelopmentOrigin(requestOrigin) ||
    (config.clientOriginRegex ? config.clientOriginRegex.test(requestOrigin) : false);

  if (isAllowedOrigin && requestOrigin) {
    res.setHeader("Access-Control-Allow-Origin", requestOrigin);
    res.setHeader("Vary", "Origin");
  } else if (!requestOrigin) {
    res.setHeader("Access-Control-Allow-Origin", config.clientOrigin);
  }
  res.setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
  res.setHeader("Access-Control-Allow-Methods", "GET,POST,PUT,PATCH,DELETE,OPTIONS");
  if (req.method === "OPTIONS") {
    if (!isAllowedOrigin) {
      res.status(403).end();
      return;
    }
    res.status(204).end();
    return;
  }

  if (!isAllowedOrigin) {
    res.status(403).json({ error: "Origin not allowed" });
    return;
  }
  next();
});

function getToken(req: express.Request) {
  const header = req.header("authorization");
  if (!header?.startsWith("Bearer ")) {
    return undefined;
  }
  return header.slice("Bearer ".length);
}

async function requireUser(req: express.Request, res: express.Response, next: express.NextFunction) {
  const userId = await store.getUserIdFromToken(getToken(req));
  if (!userId) {
    res.status(401).json({ error: "Unauthorized" });
    return;
  }
  (req as express.Request & { userId: number }).userId = userId;
  next();
}

// A client watches one list (`/ws?token=&listId=`, the PWA) or every list its account can see (`/ws?token=`, the app).
type Client = { ws: import("ws").WebSocket; userId: number; listId: string | null };
const clients = new Set<Client>();

async function broadcastList(listId: string) {
  const members = new Set(await store.getListMemberIds(listId));
  const message = JSON.stringify({ type: "list-updated", listId });
  for (const client of clients) {
    const watching = client.listId === null ? members.has(client.userId) : client.listId === listId;
    if (watching && client.ws.readyState === client.ws.OPEN) {
      client.ws.send(message);
    }
  }
}

function broadcastLists(listIds: string[]) {
  for (const listId of listIds) {
    void broadcastList(listId).catch((error) => console.error("broadcast failed", error));
  }
}

wss.on("connection", async (ws, req) => {
  // Registered before any await: a malformed frame or a reset socket emits `error`, and an `error` event with
  // no listener throws and kills the process. ws closes the socket itself after emitting it.
  ws.on("error", (error) => {
    console.warn("websocket error:", error.message);
  });

  const url = new URL(req.url ?? "", "http://localhost");
  const token = url.searchParams.get("token") ?? undefined;
  const listId = url.searchParams.get("listId");
  let userId: number | null;
  try {
    userId = await store.getUserIdFromToken(token);
  } catch (error) {
    // A database outage during connect would otherwise be an unhandled rejection, which also exits Node.
    console.error("websocket token lookup failed", error);
    ws.close();
    return;
  }

  if (!userId) {
    ws.close();
    return;
  }

  if (listId !== null) {
    try {
      await store.ensureListAccess(userId, listId);
    } catch {
      ws.close();
      return;
    }
  }

  // The socket may have failed or closed during the lookups above; its `close` has fired already, so adding it
  // now would leave a dead client in the set for good.
  if (ws.readyState !== ws.OPEN) {
    return;
  }

  const client = { ws, userId, listId };
  clients.add(client);
  ws.on("close", () => {
    clients.delete(client);
  });
});

app.get("/health", (_req, res) => {
  res.json({ ok: true });
});

app.post("/api/test/reset", (_req, res) => {
  if (!config.testRoutes || process.env.NODE_ENV !== "test") {
    res.status(404).end();
    return;
  }
  void store.resetForTests()
    .then(() => {
      res.status(204).end();
    })
    .catch(() => {
      res.status(500).json({ error: "Unable to reset test state" });
    });
});

app.post("/api/auth/google", async (req, res) => {
  const parsed = googleSignInSchema.safeParse(req.body);
  if (!parsed.success) {
    res.status(400).json({ error: parsed.error.flatten() });
    return;
  }
  let identity;
  try {
    identity = await verifyGoogleIdToken(parsed.data.idToken);
  } catch (error) {
    console.warn("Refused a Google sign-in", error instanceof Error ? error.message : error);
    res.status(401).json({ error: "Google sign-in failed" });
    return;
  }
  res.json(await store.signIn(identity.email, identity.name));
});

app.post("/api/test/login", async (req, res) => {
  if (!config.testRoutes) {
    res.status(404).end();
    return;
  }
  const parsed = testSignInSchema.safeParse(req.body);
  if (!parsed.success) {
    res.status(400).json({ error: parsed.error.flatten() });
    return;
  }
  const result = await store.signIn(parsed.data.email, parsed.data.displayName);
  res.json(result);
});

app.get("/api/session", requireUser, async (req, res) => {
  const userId = (req as express.Request & { userId: number }).userId;
  res.json(await store.getSessionPayload(userId));
});

app.get("/api/share-settings", requireUser, async (req, res) => {
  const userId = (req as express.Request & { userId: number }).userId;
  res.json({ emails: await store.getDefaultShareEmails(userId) });
});

app.put("/api/share-settings", requireUser, async (req, res) => {
  const parsed = shareSettingsSchema.safeParse(req.body);
  if (!parsed.success) {
    res.status(400).json({ error: parsed.error.flatten() });
    return;
  }
  const userId = (req as express.Request & { userId: number }).userId;
  res.json(await store.updateDefaultShareEmails(userId, parsed.data.emails));
});

app.get("/api/lists", requireUser, async (req, res) => {
  const userId = (req as express.Request & { userId: number }).userId;
  res.json(await store.getListSummaries(userId));
});

app.post("/api/lists", requireUser, async (req, res) => {
  const parsed = createListSchema.safeParse(req.body);
  if (!parsed.success) {
    res.status(400).json({ error: parsed.error.flatten() });
    return;
  }
  const userId = (req as express.Request & { userId: number }).userId;
  const id = await store.createList(userId, parsed.data.id, parsed.data.name);
  res.status(201).json({ id });
  broadcastLists([id]);
});

app.get("/api/lists/:listId", requireUser, async (req, res) => {
  const userId = (req as express.Request & { userId: number }).userId;
  try {
    res.json(await store.getListState(userId, String(req.params.listId)));
  } catch {
    res.status(403).json({ error: "Forbidden" });
  }
});

app.delete("/api/lists/:listId", requireUser, async (req, res) => {
  const userId = (req as express.Request & { userId: number }).userId;
  try {
    await store.deleteList(userId, String(req.params.listId));
    res.status(204).end();
    broadcastLists([String(req.params.listId)]);
  } catch {
    res.status(403).json({ error: "Forbidden" });
  }
});

app.get("/api/lists/:listId/item-suggestions", requireUser, async (req, res) => {
  const userId = (req as express.Request & { userId: number }).userId;
  try {
    res.json(await store.getItemSuggestions(userId, String(req.params.listId), String(req.query.q ?? "")));
  } catch {
    res.status(403).json({ error: "Forbidden" });
  }
});

app.post("/api/lists/:listId/items", requireUser, async (req, res) => {
  const parsed = addItemSchema.safeParse(req.body);
  if (!parsed.success) {
    res.status(400).json({ error: parsed.error.flatten() });
    return;
  }
  const userId = (req as express.Request & { userId: number }).userId;
  const listId = String(req.params.listId);
  try {
    const itemId = await store.addListItem(userId, listId, parsed.data.id, parsed.data.name);
    res.status(201).json({ id: itemId });
    broadcastLists([listId]);
  } catch {
    res.status(403).json({ error: "Forbidden" });
  }
});

app.patch("/api/items/:itemId", requireUser, async (req, res) => {
  const parsed = updateItemSchema.safeParse(req.body);
  if (!parsed.success) {
    res.status(400).json({ error: parsed.error.flatten() });
    return;
  }
  const userId = (req as express.Request & { userId: number }).userId;
  try {
    const listId = await store.updateItem(userId, String(req.params.itemId), parsed.data);
    res.status(204).end();
    broadcastLists([listId]);
  } catch (error) {
    res.status(400).json({ error: error instanceof Error ? error.message : "Unable to update item" });
  }
});

app.post("/api/sync/push", requireUser, async (req, res) => {
  const parsed = syncPushSchema.safeParse(req.body);
  if (!parsed.success) {
    res.status(400).json({ error: parsed.error.flatten() });
    return;
  }
  const userId = (req as express.Request & { userId: number }).userId;
  const { touchedListIds, ...answer } = await store.pushChanges(userId, parsed.data);
  res.json(answer);
  broadcastLists(touchedListIds);
});

app.get("/api/sync/changes", requireUser, async (req, res) => {
  const parsed = syncChangesQuerySchema.safeParse(req.query);
  if (!parsed.success) {
    res.status(400).json({ error: parsed.error.flatten() });
    return;
  }
  const userId = (req as express.Request & { userId: number }).userId;
  res.json(await store.getChanges(userId, parsed.data.since, parsed.data.limit));
});

// Better scan: the photo goes up as the request body (image/jpeg, png or webp), the items come back as JSON.
const readListPhoto = config.anthropicApiKey ? createScanReader(new Anthropic({ apiKey: config.anthropicApiKey })) : null;

app.post(
  "/api/scan",
  requireUser,
  express.raw({ type: [...SCAN_MEDIA_TYPES], limit: SCAN_MAX_BYTES }),
  async (req, res) => {
    if (!readListPhoto) {
      res.status(503).json({ error: "Better scan isn't set up on this server" });
      return;
    }
    const mediaType = req.header("content-type")?.split(";")[0].trim() as ScanMediaType | undefined;
    if (!mediaType || !SCAN_MEDIA_TYPES.includes(mediaType) || !Buffer.isBuffer(req.body) || req.body.length === 0) {
      res.status(415).json({ error: "Send the photo as image/jpeg, image/png or image/webp" });
      return;
    }
    try {
      res.json({ items: await readListPhoto(req.body, mediaType) });
    } catch (error) {
      if (error instanceof ScanRefused) {
        res.status(422).json({ error: "This photo couldn't be read" });
        return;
      }
      console.error("better scan failed", error instanceof Error ? error.message : error);
      res.status(502).json({ error: "Better scan failed" });
    }
  },
);

const store = new AppStore({ connectionString: config.databaseUrl });

async function start() {
  await store.initialize();
  httpServer.listen(config.port, "0.0.0.0", () => {
    console.log(`server listening on ${config.port}`);
  });
}

void start().catch((error) => {
  console.error(error);
  process.exit(1);
});
