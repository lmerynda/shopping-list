// @vitest-environment node
import Anthropic from "@anthropic-ai/sdk";
import { readFileSync } from "node:fs";
import { createServer, type IncomingHttpHeaders, type Server } from "node:http";
import type { AddressInfo } from "node:net";
import { afterAll, beforeAll, beforeEach, describe, expect, test } from "vitest";
import { createScanReader, SCAN_MODEL, ScanRefused, tidyScannedItems } from "../server/scan";

// The Claude API replaced by a local stub: the real SDK sends the real request, the stub answers like the API.
const photo = readFileSync(new URL("./fixtures/whiteboard-list.jpg", import.meta.url));
let server: Server;
let baseURL: string;
let received: { headers: IncomingHttpHeaders; body: Record<string, any> }[] = [];
let answer: { stop_reason: string; text: string };

function message(stopReason: string, text: string) {
  return {
    id: "msg_stub", type: "message", role: "assistant", model: SCAN_MODEL, stop_reason: stopReason, stop_sequence: null,
    content: text ? [{ type: "text", text }] : [],
    usage: { input_tokens: 1, output_tokens: 1 },
  };
}

beforeAll(async () => {
  server = createServer((req, res) => {
    let body = "";
    req.on("data", (chunk) => (body += chunk));
    req.on("end", () => {
      received.push({ headers: req.headers, body: JSON.parse(body) });
      res.setHeader("content-type", "application/json");
      res.end(JSON.stringify(message(answer.stop_reason, answer.text)));
    });
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  baseURL = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
});

afterAll(() => new Promise<void>((resolve) => server.close(() => resolve())));

beforeEach(() => {
  received = [];
});

const read = () => createScanReader(new Anthropic({ apiKey: "stub", baseURL, maxRetries: 0 }));

const whiteboard = [
  { name: "rodzynki", quantity: 1 }, { name: "MĄKA", quantity: 1 }, { name: "OLEJ", quantity: 1 },
  { name: "JAJKA", quantity: 2 }, { name: "MASŁO", quantity: 1 }, { name: "CUKIER", quantity: 1 },
  { name: "CYTRYNY", quantity: 1 }, { name: "POMIDORY", quantity: 1 }, { name: "CEBULA", quantity: 1 },
];

describe("readListPhoto", () => {
  test("sends the photo to the default model with a strict JSON schema and returns the items", async () => {
    answer = { stop_reason: "end_turn", text: JSON.stringify({ items: whiteboard }) };
    expect(await read()(photo, "image/jpeg")).toEqual(whiteboard);

    expect(received).toHaveLength(1);
    const { headers, body } = received[0];
    // The key travels as a bearer token on this API version.
    expect(headers.authorization).toBe("Bearer stub");
    expect(headers["anthropic-beta"]).toContain("server-side-fallback-2026-07-01");
    expect(body.model).toBe("claude-opus-5-5");
    expect(body.fallbacks).toBe("default");
    expect(body.thinking).toBeUndefined();
    expect(body.output_config.format.type).toBe("json_schema");
    expect(body.output_config.format.schema.properties.items.items.required).toEqual(["name", "quantity"]);
    const [image, text] = body.messages[0].content;
    expect(image.source).toEqual({ type: "base64", media_type: "image/jpeg", data: photo.toString("base64") });
    expect(text.type).toBe("text");
  });

  test("an empty list is an answer, not an error", async () => {
    answer = { stop_reason: "end_turn", text: '{"items":[]}' };
    expect(await read()(photo, "image/png")).toEqual([]);
    expect(received[0].body.messages[0].content[0].source.media_type).toBe("image/png");
  });

  test("a refusal throws ScanRefused", async () => {
    answer = { stop_reason: "refusal", text: "" };
    await expect(read()(photo, "image/jpeg")).rejects.toBeInstanceOf(ScanRefused);
  });

  test("an answer that isn't the schema throws", async () => {
    answer = { stop_reason: "max_tokens", text: '{"items":[{"name":"OL' };
    await expect(read()(photo, "image/jpeg")).rejects.toThrow();
    answer = { stop_reason: "end_turn", text: '{"items":[{"name":"OLEJ"}]}' };
    await expect(read()(photo, "image/jpeg")).rejects.toThrow();
  });
});

describe("tidyScannedItems", () => {
  test("trims, drops empty and overlong names, and clamps the quantity", () => {
    expect(
      tidyScannedItems([
        { name: "  MĄKA  ", quantity: 1 },
        { name: "   ", quantity: 1 },
        { name: "", quantity: 3 },
        { name: "y".repeat(120), quantity: 0 },
        { name: "y".repeat(121), quantity: 1 },
        { name: "JAJKA", quantity: -2 },
        { name: "ŁOSOŚ  wędzony", quantity: 1000 },
        { name: "CUKIER", quantity: 2.7 },
      ]),
    ).toEqual([
      { name: "MĄKA", quantity: 1 },
      { name: "y".repeat(120), quantity: 1 },
      { name: "JAJKA", quantity: 1 },
      { name: "ŁOSOŚ wędzony", quantity: 99 },
      { name: "CUKIER", quantity: 2 },
    ]);
  });

  test("keeps a repeated name once, with the larger quantity, in first-seen order and spelling", () => {
    expect(tidyScannedItems([{ name: "Jajka", quantity: 1 }, { name: "ser", quantity: 1 }, { name: "JAJKA", quantity: 12 }])).toEqual([
      { name: "Jajka", quantity: 12 },
      { name: "ser", quantity: 1 },
    ]);
  });
});
