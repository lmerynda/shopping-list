// @vitest-environment node
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { randomUUID } from "node:crypto";
import type pg from "pg";
import { syncPushSchema, type SyncPush } from "../server/schema";
import { AppStore, type SyncItem, type SyncList } from "../server/store";
import { freshDatabase } from "./pg";

const minutesAgo = (minutes: number) => new Date(Date.now() - minutes * 60_000).toISOString();

/** A push from a new device each time (a fresh deviceId), unless one is given; reuse the result to send it again. */
function push(partial: Partial<SyncPush>): SyncPush {
  return syncPushSchema.parse({ deviceId: randomUUID(), lists: [], items: [], ...partial });
}

function item(listId: string, name: string, overrides: Partial<SyncPush["items"][number]> = {}) {
  const at = minutesAgo(10);
  return { id: randomUUID(), listId, name, status: "active" as const, createdAt: at, updatedAt: at, completedAt: null, rev: 1, ...overrides };
}

describe("sync", () => {
  let pool: pg.Pool;
  let store: AppStore;
  let owner: number;
  let wife: number;
  let stranger: number;

  beforeEach(async () => {
    pool = await freshDatabase("sync_test");
    store = new AppStore({ db: pool });
    await store.initialize();
    owner = (await store.devLogin("owner@example.com", "Owner")).session.user.id;
    await store.updateDefaultShareEmails(owner, ["wife@example.com"]);
    wife = (await store.devLogin("wife@example.com", "Wife")).session.user.id;
    stranger = (await store.devLogin("stranger@example.com", "Stranger")).session.user.id;
  });

  afterEach(async () => {
    await pool.end();
  });

  async function newList(name = "Weekend") {
    const id = randomUUID();
    await store.pushChanges(owner, push({ lists: [{ id, name, createdAt: minutesAgo(30), deleted: false, shareEmails: ["wife@example.com"] }] }));
    return id;
  }

  test("push creates lists and items with the client's ids, with default shares", async () => {
    const listId = randomUUID();
    const milk = item(listId, "Jabłka i mleko");
    const answer = await store.pushChanges(
      owner,
      push({ lists: [{ id: listId, name: "Weekend", createdAt: minutesAgo(30), deleted: false, shareEmails: ["wife@example.com"] }], items: [milk] }),
    );

    expect(answer.lists[0]).toMatchObject({ id: listId, name: "Weekend", ownerId: owner, ownerName: "Owner", deleted: false });
    expect(answer.items[0]).toMatchObject({ id: milk.id, listId, name: "Jabłka i mleko", normalizedName: "jabłka i mleko", status: "active" });
    expect(answer.touchedListIds).toEqual([listId]);
    expect((await store.getListSummaries(wife)).map((list) => list.id)).toContain(listId);
  });

  test("an empty push is fine and changes nothing", async () => {
    expect(await store.pushChanges(owner, push({}))).toEqual({ lists: [], items: [], touchedListIds: [] });
  });

  test("pushing the same changes twice is idempotent", async () => {
    const listId = randomUUID();
    const body = push({ lists: [{ id: listId, name: "Weekend", createdAt: minutesAgo(30), deleted: false, shareEmails: ["wife@example.com"] }], items: [item(listId, "Milk")] });
    const first = await store.pushChanges(owner, body);
    const second = await store.pushChanges(owner, body);

    expect(second.lists).toEqual(first.lists);
    expect(second.items).toEqual(first.items);
    expect(second.touchedListIds).toEqual([]);
    expect((await store.getListState(owner, listId)).activeItems).toHaveLength(1);
  });

  test("last edit wins: an older offline edit does not undo a newer one", async () => {
    const listId = await newList();
    const milk = item(listId, "Milk", { createdAt: minutesAgo(60), updatedAt: minutesAgo(60) });
    await store.pushChanges(owner, push({ items: [milk] }));

    // The partner re-adds/edits online now (server time) ...
    await store.updateItem(wife, milk.id, { status: "active", name: "Milk 2%" });
    // ... and the shopper's check-off from 20 minutes ago arrives late.
    const answer = await store.pushChanges(
      owner,
      push({ items: [{ ...milk, status: "completed", updatedAt: minutesAgo(20), completedAt: minutesAgo(20) }] }),
    );

    expect(answer.items[0]).toMatchObject({ status: "active", name: "Milk 2%" });
    expect(answer.touchedListIds).toEqual([]);
  });

  test("last edit wins: a newer offline edit replaces an older one", async () => {
    const listId = await newList();
    const milk = item(listId, "Milk", { createdAt: minutesAgo(60), updatedAt: minutesAgo(60) });
    await store.pushChanges(owner, push({ items: [milk] }));

    const checkedAt = minutesAgo(5);
    const answer = await store.pushChanges(owner, push({ items: [{ ...milk, status: "completed", updatedAt: checkedAt, completedAt: checkedAt }] }));

    expect(answer.items[0]).toMatchObject({ status: "completed", updatedAt: checkedAt, completedAt: checkedAt });
    expect(answer.touchedListIds).toEqual([listId]);
  });

  test("an edit time in the future is clamped to the server's now", async () => {
    const listId = await newList();
    const future = new Date(Date.now() + 365 * 24 * 3600_000).toISOString();
    const milk = item(listId, "Milk", { updatedAt: future });
    const answer = await store.pushChanges(owner, push({ items: [milk] }));

    const stored = answer.items[0] as SyncItem;
    expect(Date.parse(stored.updatedAt)).toBeLessThanOrEqual(Date.now());
    // So a later real edit still wins.
    await store.updateItem(wife, milk.id, { status: "completed" });
    expect((await store.getListState(owner, listId)).completedItems.map((entry) => entry.id)).toEqual([milk.id]);
  });

  test("a second active item with the same name merges into the first as a tombstone", async () => {
    const listId = await newList();
    const first = item(listId, "Milk");
    const second = item(listId, "  MILK ");
    await store.pushChanges(owner, push({ items: [first] }));
    const answer = await store.pushChanges(wife, push({ items: [second] }));

    expect(answer.items[0]).toMatchObject({ id: second.id, deleted: true });
    const state = await store.getListState(owner, listId);
    expect(state.activeItems.map((entry) => entry.id)).toEqual([first.id]);
  });

  test("a new checked item of a name that is to buy merges into it; the newer edit decides", async () => {
    const listId = await newList();
    const milk = item(listId, "Milk", { createdAt: minutesAgo(20), updatedAt: minutesAgo(20) });
    await store.pushChanges(owner, push({ items: [milk] }));

    const older = item(listId, "milk", { createdAt: minutesAgo(30), updatedAt: minutesAgo(30), status: "completed", completedAt: minutesAgo(30) });
    expect((await store.pushChanges(owner, push({ items: [older] }))).items[0]).toMatchObject({ id: older.id, deleted: true });
    expect((await store.getListState(owner, listId)).activeItems.map((row) => row.id)).toEqual([milk.id]);

    const newer = item(listId, "milk", { createdAt: minutesAgo(5), updatedAt: minutesAgo(5), status: "completed", completedAt: minutesAgo(5) });
    expect((await store.pushChanges(owner, push({ items: [newer] }))).items[0]).toMatchObject({ id: newer.id, deleted: true });
    const state = await store.getListState(owner, listId);
    expect(state.activeItems).toEqual([]);
    expect(state.completedItems.map((row) => row.id)).toEqual([milk.id]);
  });

  test("items pushed into a deleted list come back gone", async () => {
    const listId = await newList();
    await store.deleteList(owner, listId);
    const late = item(listId, "Chips");
    const answer = await store.pushChanges(wife, push({ items: [late] }));
    expect(answer.items).toEqual([{ id: late.id, gone: true }]);
  });

  test("a list the account can't see comes back gone, and its items too", async () => {
    const listId = await newList();
    const sneaky = item(listId, "Chips");
    const answer = await store.pushChanges(
      stranger,
      push({ lists: [{ id: listId, name: "Mine now", createdAt: minutesAgo(1), deleted: true, shareEmails: ["wife@example.com"] }], items: [sneaky] }),
    );
    expect(answer.lists).toEqual([{ id: listId, gone: true }]);
    expect(answer.items).toEqual([{ id: sneaky.id, gone: true }]);
    expect((await store.getListState(owner, listId)).list.name).toBe("Weekend");
  });

  test("a member's delete is refused and the answer restores the list", async () => {
    const listId = await newList();
    const answer = await store.pushChanges(wife, push({ lists: [{ id: listId, name: "Weekend", createdAt: minutesAgo(30), deleted: true, shareEmails: ["wife@example.com"] }] }));
    expect(answer.lists[0]).toMatchObject({ id: listId, deleted: false });
  });

  test("the owner's delete tombstones the list for every member's feed", async () => {
    const listId = await newList();
    await store.pushChanges(owner, push({ items: [item(listId, "Milk")] }));
    const before = await store.getChanges(wife, 0, 500);

    await store.pushChanges(owner, push({ lists: [{ id: listId, name: "Weekend", createdAt: minutesAgo(30), deleted: true, shareEmails: ["wife@example.com"] }] }));
    const after = await store.getChanges(wife, before.cursor, 500);

    expect(after.lists).toEqual([expect.objectContaining({ id: listId, deleted: true })]);
    expect(after.items).toEqual([]);
  });

  test("a list deleted before the server ever saw it is gone", async () => {
    const listId = randomUUID();
    const answer = await store.pushChanges(owner, push({ lists: [{ id: listId, name: "Oops", createdAt: minutesAgo(1), deleted: true, shareEmails: ["wife@example.com"] }] }));
    expect(answer.lists).toEqual([{ id: listId, gone: true }]);
  });

  test("the changes feed only shows lists the account can see", async () => {
    const listId = await newList();
    await store.pushChanges(owner, push({ items: [item(listId, "Milk")] }));

    const strangerFeed = await store.getChanges(stranger, 0, 500);
    expect(strangerFeed.lists.map((list) => list.id)).not.toContain(listId);
    expect(strangerFeed.items).toEqual([]);

    const wifeFeed = await store.getChanges(wife, 0, 500);
    expect(wifeFeed.lists.map((list) => list.id)).toContain(listId);
    expect(wifeFeed.items.map((entry) => entry.name)).toEqual(["Milk"]);
  });

  test("the changes feed pages in version order and the cursor resumes exactly", async () => {
    const listId = await newList();
    const names = Array.from({ length: 12 }, (_, index) => `Item ${index + 1}`);
    for (const name of names) {
      await store.pushChanges(owner, push({ items: [item(listId, name)] }));
    }

    const seen: Array<SyncList | SyncItem> = [];
    let cursor = 0;
    let pages = 0;
    for (;;) {
      const page = await store.getChanges(owner, cursor, 5);
      pages += 1;
      seen.push(...page.lists, ...page.items);
      expect(page.lists.length + page.items.length).toBeLessThanOrEqual(5);
      expect(page.cursor).toBeGreaterThanOrEqual(cursor);
      cursor = page.cursor;
      if (!page.hasMore) break;
    }

    const versions = seen.map((row) => row.version);
    expect(new Set(versions).size).toBe(versions.length);
    expect(seen.filter((row) => "listId" in row).map((row) => row.name).sort()).toEqual([...names].sort());
    expect(pages).toBeGreaterThan(2);
    // Beyond the end: nothing, and the cursor stays.
    expect(await store.getChanges(owner, cursor, 5)).toEqual({ cursor, hasMore: false, lists: [], items: [] });
    expect(await store.getChanges(owner, Number.MAX_SAFE_INTEGER, 5)).toMatchObject({ lists: [], items: [], hasMore: false });
  });

  test("concurrent pushes never let a reader skip a version", async () => {
    const listId = await newList();
    const start = (await store.getChanges(owner, 0, 500)).cursor;
    const writers = Array.from({ length: 20 }, (_, index) => store.pushChanges(owner, push({ items: [item(listId, `Concurrent ${index}`)] })));
    const reads: number[] = [];
    let cursor = start;
    const reader = (async () => {
      for (let round = 0; round < 40; round++) {
        const page = await store.getChanges(owner, cursor, 500);
        reads.push(...page.items.map((entry) => entry.version));
        cursor = page.cursor;
      }
    })();
    await Promise.all([...writers, reader]);
    const rest = await store.getChanges(owner, cursor, 500);
    reads.push(...rest.items.map((entry) => entry.version));

    expect(new Set(reads).size).toBe(20);
  });

  test("a reader never gets an item before its list, even while new lists are being made", async () => {
    // Each push makes a list and its first item; a reader pulling meanwhile must see every list no later than its items.
    const start = (await store.getChanges(wife, 0, 500)).cursor;
    const writers = Array.from({ length: 15 }, (_, index) => {
      const listId = randomUUID();
      return store.pushChanges(
        owner,
        push({ lists: [{ id: listId, name: `L${index}`, createdAt: minutesAgo(1), deleted: false, shareEmails: ["wife@example.com"] }], items: [item(listId, "Milk")] }),
      );
    });
    const seenLists = new Set<string>();
    const orphans: string[] = [];
    let cursor = start;
    const reader = (async () => {
      for (let round = 0; round < 40; round++) {
        const page = await store.getChanges(wife, cursor, 500);
        page.lists.forEach((list) => seenLists.add(list.id));
        page.items.forEach((entry) => { if (!seenLists.has(entry.listId)) orphans.push(entry.listId); });
        cursor = page.cursor;
      }
    })();
    await Promise.all([...writers, reader]);
    const rest = await store.getChanges(wife, cursor, 500);
    rest.lists.forEach((list) => seenLists.add(list.id));
    rest.items.forEach((entry) => { if (!seenLists.has(entry.listId)) orphans.push(entry.listId); });

    expect(orphans).toEqual([]);
    expect(seenLists.size).toBe(15);
  });

  test("the owner is told who a list is shared with; members are not", async () => {
    const listId = await newList();
    expect((await store.getChanges(owner, 0, 500)).lists.find((list) => list.id === listId)?.shareEmails).toEqual(["wife@example.com"]);
    expect((await store.getChanges(wife, 0, 500)).lists.find((list) => list.id === listId)?.shareEmails).toEqual([]);
  });

  test("a retried edit changes nothing, whoever edited the item since and whatever the clock says", async () => {
    // Phone A's clock is an hour fast: its edit is clamped to server time on arrival.
    const listId = await newList();
    const phoneA = randomUUID();
    const phoneB = randomUUID();
    const ahead = new Date(Date.now() + 60 * 60_000).toISOString();
    const milk = item(listId, "Milk", { createdAt: minutesAgo(10), updatedAt: minutesAgo(10), rev: 1 });
    await store.pushChanges(owner, push({ deviceId: phoneA, items: [milk] }));
    const check = push({ deviceId: phoneA, items: [{ ...milk, status: "completed", updatedAt: ahead, completedAt: ahead, rev: 2 }] });
    await store.pushChanges(owner, check);

    // The partner re-adds Milk on their phone (a native push, not the web); then A's answer was lost and it retries.
    await new Promise((resolve) => setTimeout(resolve, 20));
    await store.pushChanges(wife, push({ deviceId: phoneB, items: [{ ...milk, status: "active", updatedAt: new Date(Date.now() + 2 * 60 * 60_000).toISOString(), rev: 1 }] }));
    expect((await store.getListState(owner, listId)).activeItems.map((row) => row.id)).toEqual([milk.id]);
    await store.pushChanges(owner, check);
    expect((await store.getListState(owner, listId)).activeItems.map((row) => row.id)).toEqual([milk.id]);

    // The web re-add path too.
    await store.updateItem(owner, milk.id, { status: "completed" });
    await store.updateItem(wife, milk.id, { status: "active" });
    await store.pushChanges(owner, check);
    expect((await store.getListState(owner, listId)).activeItems.map((row) => row.id)).toEqual([milk.id]);
  });

  test("REST writes from the PWA show up in the changes feed too", async () => {
    const listId = await newList();
    const cursor = (await store.getChanges(owner, 0, 500)).cursor;
    const itemId = await store.addListItem(wife, listId, randomUUID(), "Bread");
    const page = await store.getChanges(owner, cursor, 500);
    expect(page.items).toEqual([expect.objectContaining({ id: itemId, name: "Bread", status: "active" })]);
  });

  test("members of a list are its owner and the users it is shared with", async () => {
    const listId = await newList();
    expect((await store.getListMemberIds(listId)).sort()).toEqual([owner, wife].sort());
  });

  test("the push schema enforces the boundaries", () => {
    const listId = randomUUID();
    const device = randomUUID();
    const ok = (body: object) => syncPushSchema.safeParse({ deviceId: device, ...body }).success;
    expect(ok({ lists: [], items: [] })).toBe(true);
    // The device id and each item's revision identify an edit; both are required.
    expect(syncPushSchema.safeParse({ lists: [], items: [] }).success).toBe(false);
    expect(ok({ deviceId: "phone-1", lists: [], items: [] })).toBe(false);
    expect(ok({ lists: [], items: [{ ...item(listId, "Milk"), rev: undefined }] })).toBe(false);
    expect(ok({ lists: [], items: [item(listId, "Milk", { rev: -1 })] })).toBe(false);
    expect(ok({ lists: [], items: [item(listId, "Milk", { rev: 1.5 })] })).toBe(false);
    expect(ok({ lists: [] })).toBe(false);
    expect(ok({ lists: [], items: [item(listId, "x".repeat(120))] })).toBe(true);
    expect(ok({ lists: [], items: [item(listId, "x".repeat(121))] })).toBe(false);
    expect(ok({ lists: [], items: [item(listId, "   ")] })).toBe(false);
    expect(ok({ lists: [], items: [{ ...item(listId, "Milk"), id: "42" }] })).toBe(false);
    expect(ok({ lists: [], items: [{ ...item(listId, "Milk"), status: "deleted" }] })).toBe(false);
    expect(ok({ lists: [], items: [{ ...item(listId, "Milk"), updatedAt: "yesterday" }] })).toBe(false);
    expect(ok({ lists: [{ id: listId, name: "x".repeat(80), createdAt: minutesAgo(1), deleted: false, shareEmails: ["wife@example.com"] }], items: [] })).toBe(true);
    expect(ok({ lists: [{ id: listId, name: "x".repeat(81), createdAt: minutesAgo(1), deleted: false, shareEmails: ["wife@example.com"] }], items: [] })).toBe(false);
    expect(ok({ lists: [], items: Array.from({ length: 501 }, () => item(listId, "Milk")) })).toBe(false);
    // The sharing snapshot is required, holds emails only, and has a sane cap.
    const list = { id: listId, name: "Weekend", createdAt: minutesAgo(1), deleted: false };
    expect(ok({ lists: [list], items: [] })).toBe(false);
    expect(ok({ lists: [{ ...list, shareEmails: [] }], items: [] })).toBe(true);
    expect(ok({ lists: [{ ...list, shareEmails: ["not an email"] }], items: [] })).toBe(false);
    expect(ok({ lists: [{ ...list, shareEmails: Array.from({ length: 20 }, (_, i) => `p${i}@example.com`) }], items: [] })).toBe(true);
    expect(ok({ lists: [{ ...list, shareEmails: Array.from({ length: 21 }, (_, i) => `p${i}@example.com`) }], items: [] })).toBe(false);
  });

  test("a list is shared as it was when made, not with defaults added before it reached the server", async () => {
    // Made offline while sharing nothing; meanwhile the owner's defaults name the wife (set in beforeEach).
    const privateId = randomUUID();
    const sharedId = randomUUID();
    await store.pushChanges(
      owner,
      push({
        lists: [
          { id: privateId, name: "Private", createdAt: minutesAgo(30), deleted: false, shareEmails: [] },
          { id: sharedId, name: "Shared", createdAt: minutesAgo(30), deleted: false, shareEmails: ["Wife@Example.com", "wife@example.com"] },
        ],
      }),
    );
    const wifeSees = (await store.getListSummaries(wife)).map((list) => list.id);
    expect(wifeSees).toContain(sharedId);
    expect(wifeSees).not.toContain(privateId);
    expect((await store.getListSummaries(owner)).find((list) => list.id === privateId)?.shared).toBe(false);
  });

  test("a new item whose name is checked on the list puts that item back: one Milk, never two", async () => {
    const listId = await newList();
    const milk = item(listId, "Milk", { createdAt: minutesAgo(20), updatedAt: minutesAgo(20) });
    await store.pushChanges(owner, push({ items: [milk] }));
    await store.pushChanges(owner, push({ items: [{ ...milk, status: "completed", updatedAt: minutesAgo(15), completedAt: minutesAgo(15) }] }));

    const again = item(listId, "milk", { createdAt: minutesAgo(5), updatedAt: minutesAgo(5) });
    const answer = await store.pushChanges(owner, push({ items: [again] }));
    expect(answer.items[0]).toMatchObject({ id: again.id, deleted: true });

    const state = await store.getListState(owner, listId);
    expect(state.activeItems.map((row) => [row.id, row.name])).toEqual([[milk.id, "milk"]]);
    expect(state.completedItems).toEqual([]);
  });

  test("two offline check-offs of one name leave one checked item", async () => {
    const listId = await newList();
    const first = item(listId, "Eggs", { status: "completed", completedAt: minutesAgo(10) });
    const second = item(listId, "Eggs", { status: "completed", completedAt: minutesAgo(9) });
    await store.pushChanges(owner, push({ items: [first, second] }));
    const state = await store.getListState(owner, listId);
    expect(state.completedItems.map((row) => row.id)).toEqual([first.id]);
    expect(state.activeItems).toEqual([]);
  });

  test("an older offline add does not undo a partner's later check, whichever arrives first", async () => {
    // My offline add of Milk at 10:00; the partner adds Milk and checks it at 10:05.
    const listId = await newList();
    const mine = item(listId, "Milk", { createdAt: minutesAgo(30), updatedAt: minutesAgo(30) });
    const theirs = item(listId, "Milk", { createdAt: minutesAgo(26), updatedAt: minutesAgo(25), status: "completed", completedAt: minutesAgo(25) });

    await store.pushChanges(wife, push({ items: [theirs] }));
    await store.pushChanges(owner, push({ items: [mine] }));
    let state = await store.getListState(owner, listId);
    expect(state.activeItems).toEqual([]);
    expect(state.completedItems.map((row) => row.id)).toEqual([theirs.id]);

    // The other order: my older add first, then their newer check.
    const other = await newList("Other");
    const mine2 = { ...mine, id: randomUUID(), listId: other };
    const theirs2 = { ...theirs, id: randomUUID(), listId: other };
    await store.pushChanges(owner, push({ items: [mine2] }));
    await store.pushChanges(wife, push({ items: [theirs2] }));
    state = await store.getListState(owner, other);
    expect(state.activeItems).toEqual([]);
    expect(state.completedItems.map((row) => row.id)).toEqual([mine2.id]);
  });

  test("a newer edit under an id that merged away reaches the surviving item", async () => {
    // Two phones add Milk; the second add merges into the first, but that phone never gets the answer.
    const listId = await newList();
    const first = item(listId, "Milk", { createdAt: minutesAgo(20), updatedAt: minutesAgo(20) });
    await store.pushChanges(owner, push({ items: [first] }));
    const second = item(listId, "Milk", { createdAt: minutesAgo(15), updatedAt: minutesAgo(15) });
    await store.pushChanges(wife, push({ items: [second] }));

    // That phone checks its Milk offline, then reconnects: the check reaches the one Milk.
    const checked = { ...second, status: "completed" as const, updatedAt: minutesAgo(5), completedAt: minutesAgo(5) };
    const answer = await store.pushChanges(wife, push({ items: [checked] }));
    expect(answer.items[0]).toMatchObject({ id: second.id, deleted: true });
    expect(answer.touchedListIds).toEqual([listId]);
    const state = await store.getListState(owner, listId);
    expect(state.activeItems).toEqual([]);
    expect(state.completedItems.map((row) => row.id)).toEqual([first.id]);

    // An older edit under that id afterwards changes nothing.
    await store.pushChanges(wife, push({ items: [{ ...second, updatedAt: minutesAgo(10) }] }));
    expect((await store.getListState(owner, listId)).completedItems.map((row) => row.id)).toEqual([first.id]);
  });

  test("a newer offline add puts a checked item back, and replaying it changes nothing", async () => {
    const listId = await newList();
    const milk = item(listId, "Milk", { createdAt: minutesAgo(40), updatedAt: minutesAgo(40), status: "completed", completedAt: minutesAgo(40) });
    await store.pushChanges(owner, push({ items: [milk] }));
    const again = item(listId, "milk", { createdAt: minutesAgo(5), updatedAt: minutesAgo(5) });
    await store.pushChanges(wife, push({ items: [again] }));
    expect((await store.getListState(owner, listId)).activeItems.map((row) => row.id)).toEqual([milk.id]);

    // The partner checks it again; a replay of the same add must not put it back.
    await store.pushChanges(owner, push({ items: [{ ...milk, name: "milk", status: "completed", updatedAt: minutesAgo(1), completedAt: minutesAgo(1) }] }));
    const replay = await store.pushChanges(wife, push({ items: [again] }));
    expect(replay.items[0]).toMatchObject({ id: again.id, deleted: true });
    const state = await store.getListState(owner, listId);
    expect(state.activeItems).toEqual([]);
    expect(state.completedItems.map((row) => row.id)).toEqual([milk.id]);
  });
});
