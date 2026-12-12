import Anthropic from "@anthropic-ai/sdk";
import { z } from "zod";

// "Better scan": a Claude vision model reads a photo of a shopping list (handwriting included) and returns its items.
// The app's default scan runs ML Kit on the phone; this one is opt-in, per photo.

export const SCAN_MODEL = "claude-opus-5-5";
export const SCAN_MEDIA_TYPES = ["image/jpeg", "image/png", "image/webp"] as const;
export type ScanMediaType = (typeof SCAN_MEDIA_TYPES)[number];
export const SCAN_MAX_BYTES = 8 * 1024 * 1024;
const NAME_MAX = 120; // the item name limit (server/schema.ts, the app's ITEM_NAME_MAX)
const QUANTITY_MAX = 99; // the app's SCAN_QUANTITY_MAX

export type ScannedItem = { name: string; quantity: number };

export class ScanRefused extends Error {}

const answerSchema = z.object({
  items: z.array(z.object({ name: z.string(), quantity: z.number() })),
});

const SYSTEM = `You read photos of shopping lists (whiteboards, paper notes, receipts of intent) for a grocery list app.
Return every item on the list as {name, quantity}, top to bottom.
- name: the product as written, in the list's own language, spelling and letter case (do not translate, expand or fix it).
- quantity: how many to buy when the list says so ("JAJKA 2x", "x3", "2 szt." give 2, 3, 2), otherwise 1. Leave the count out of the name.
- Leave out marks and notes that are not products: "(!)", underlines, ticks, arrows, prices, headings such as "Zakupy".
- Leave out lines cut off by the photo's edge or too unclear to read; never guess a product that is not written.
- No items at all (not a list, unreadable) is a valid answer: return an empty list.`;

// Strict structured output: the answer is exactly this shape.
const OUTPUT_SCHEMA = {
  type: "object",
  properties: {
    items: {
      type: "array",
      items: {
        type: "object",
        properties: { name: { type: "string" }, quantity: { type: "integer" } },
        required: ["name", "quantity"],
        additionalProperties: false,
      },
    },
  },
  required: ["items"],
  additionalProperties: false,
} as const;

/** The model's items made safe for the list: trimmed, 1-120 characters, quantity 1-99, each name once. */
export function tidyScannedItems(items: ScannedItem[]): ScannedItem[] {
  const seen = new Map<string, ScannedItem>();
  for (const item of items) {
    const name = item.name.replace(/\s+/g, " ").trim();
    if (name.length === 0 || name.length > NAME_MAX) continue;
    const quantity = Number.isFinite(item.quantity) ? Math.min(Math.max(Math.trunc(item.quantity), 1), QUANTITY_MAX) : 1;
    const key = name.toLowerCase();
    const earlier = seen.get(key);
    seen.set(key, earlier ? { ...earlier, quantity: Math.max(earlier.quantity, quantity) } : { name, quantity });
  }
  return [...seen.values()];
}

export function createScanReader(client: Anthropic) {
  return async function readListPhoto(image: Buffer, mediaType: ScanMediaType): Promise<ScannedItem[]> {
    const response = await client.beta.messages.create({
      model: SCAN_MODEL,
      max_tokens: 16000,
      // A refusal is rerun on the fallback model the API picks for its category, inside the same call.
      betas: ["server-side-fallback-2026-07-01"],
      fallbacks: "default",
      output_config: { effort: "medium", format: { type: "json_schema", schema: OUTPUT_SCHEMA } },
      system: SYSTEM,
      messages: [
        {
          role: "user",
          content: [
            { type: "image", source: { type: "base64", media_type: mediaType, data: image.toString("base64") } },
            { type: "text", text: "List the items on this shopping list." },
          ],
        },
      ],
    });
    if (response.stop_reason === "refusal") {
      throw new ScanRefused("The model declined to read this photo");
    }
    const text = response.content.flatMap((block) => (block.type === "text" ? [block.text] : [])).join("");
    // Structured output guarantees the shape, but this is still an outside answer: parse it, don't trust it.
    return tidyScannedItems(answerSchema.parse(JSON.parse(text)).items);
  };
}
