import { z } from "zod";

export const requestCodeSchema = z.object({
  email: z.string().email(),
  displayName: z.string().trim().min(1).max(80).optional(),
});

export const verifyCodeSchema = z.object({
  email: z.string().email(),
  code: z.string().trim().min(6).max(12),
});

export const createListSchema = z.object({
  id: z.uuid(),
  name: z.string().trim().min(1).max(80),
});

/** Default sharing: at most 20 people. A list's sharing snapshot (sync push) has the same limits. */
export const shareEmailSchema = z.email().max(254);
export const MAX_SHARE_EMAILS = 20;

export const shareSettingsSchema = z.object({
  emails: z.array(shareEmailSchema).max(MAX_SHARE_EMAILS),
});

export const addItemSchema = z.object({
  id: z.uuid(),
  name: z.string().trim().min(1).max(120),
});

export const updateItemSchema = z.object({
  name: z.string().trim().min(1).max(120).optional(),
  status: z.enum(["active", "completed"]).optional(),
});

const isoTime = z.iso.datetime({ offset: true });

export const syncPushSchema = z.object({
  /** The pushing device (a random id it keeps); with each item's `rev` it identifies an edit, so retries are no-ops. */
  deviceId: z.uuid(),
  lists: z
    .array(
      z.object({
        id: z.uuid(),
        name: z.string().trim().min(1).max(80),
        createdAt: isoTime,
        deleted: z.boolean(),
        // Who the list was shared with when it was made (the device's default sharing then). A list made offline
        // must not pick up defaults added before it reached the server.
        shareEmails: z.array(shareEmailSchema).max(MAX_SHARE_EMAILS),
      }),
    )
    .max(500),
  items: z
    .array(
      z.object({
        id: z.uuid(),
        listId: z.uuid(),
        name: z.string().trim().min(1).max(120),
        status: z.enum(["active", "completed"]),
        createdAt: isoTime,
        updatedAt: isoTime,
        completedAt: isoTime.nullable(),
        /** The device's revision of this item: higher for each local edit. */
        rev: z.number().int().min(0),
      }),
    )
    .max(500),
});

export type SyncPush = z.infer<typeof syncPushSchema>;

export const syncChangesQuerySchema = z.object({
  since: z.coerce.number().int().min(0),
  limit: z.coerce.number().int().min(1).max(500),
});
