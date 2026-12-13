# Native Android app: plan

Decided 2026-11-25 (see `CLAUDE.md`): Android only, Kotlin + Jetpack Compose like Commander, the PWA's full feature set and no extras, offline-first with the existing backend as the sync service, development against the local stack only. The app works with no account at all; signing in turns on sync and sharing.

## Feature set (parity with the PWA)

| PWA feature | Native app |
|---|---|
| Sign in with Google (Google Identity Services button; the ID token goes to `/api/auth/google`) | Credential Manager's "Sign in with Google" sheet, reached from Settings ("Sign in to sync"); the dev app also has the local stack's test sign-in. Optional: the app starts without an account. |
| Lists home: count of items to buy, list rows with active/checked counts, "Shared by X" / "Private list", the only list opens by itself | Same |
| Create list | Same, offline too |
| List screen: active items grouped by category order, mark bought, collapsible "Checked" section with re-add, add box with suggestions, duplicate active adds are ignored | Same, offline too. Suggestions are computed on the device (see below). |
| Delete list (owner only, with confirmation) | Same, offline too |
| Settings: account, dark theme, default sharing emails, sign out | Same. Default sharing needs an account; edits made offline are queued. |
| Live updates while a list is open | Live updates for every list the account can see (home counts too) |

Item suggestions: the PWA asks the server, which ranks the user's history, the list's history and a fixed catalog. The app ranks the same catalog, the names on its lists, and its own item dictionary (`item_history`, the device copy of `user_item_history`: every added name with its use count and last use, kept when its list is deleted and cleared at sign-out), with the same scoring weights (user beats list beats catalog, use count, recency, prefix and exact-match bonuses). It works offline. History built in the PWA or on another device is not on the device.

## Android architecture

`android/` holds a single-module Gradle project (`com.lmerynda.shoppinglist`), Commander's Gradle setup with Room (KSP) and OkHttp added. `android/gradle.sh` sets `JAVA_HOME`, `ANDROID_HOME` and `GRADLE_USER_HOME=F:\Android\gradle-home` so caches and builds stay off C:.

- **Room database = the source of truth.** Tables `lists`, `items`, `kv` (session, cursor, settings). Screens observe Room `Flow`s; nothing in the UI waits on the network.
- **Repository** applies every user action to Room in one transaction: write the row, set `dirty = 1`, bump `localRev`, then poke the sync engine. Local rules mirror the server: name normalization, category inference (ported from `src/lib/categories.ts`), ignore an add when an active item with the same normalized name exists.
- **SyncEngine** (only when signed in): push dirty rows, apply the server's answer, then pull changes since the cursor, repeated until nothing is dirty and the pull is empty. Triggers: a local edit, a `/ws` message, the network coming back (ConnectivityManager callback), the app coming to the foreground, and a WorkManager one-shot job with a network constraint so edits made just before closing the app still sync. Failures back off (1 s doubling to 60 s) and never drop local data.
- **Live channel:** one account-wide WebSocket `/ws?token=` (no `listId`). Any `list-updated` message triggers a sync.
- **UI:** Compose + Material 3, four screens (Home, List, Settings, Sign in) with state-based navigation and system Back. Light/dark follows the system until the user flips the switch, as in the PWA.
- **Base URL:** debug builds use `http://127.0.0.1:4000` with `adb reverse tcp:4000 tcp:4000`, as Commander does; no build in this work points at Railway.

## Sync protocol

### IDs and clocks

- Lists and items get UUIDs from whichever client creates them (the app, or the PWA via `crypto.randomUUID()`). The server takes them as given; a duplicate ID is an upsert, never a second row. Users keep integer IDs (server-assigned).
- Every list and item row carries `version BIGINT` from one Postgres sequence, set on each write. All writes run in a transaction that first takes `pg_advisory_xact_lock`, so version order equals commit order and a reader can never skip a version that commits late.
- `items.updated_at` is the edit time. The app sends the device clock at the moment of the edit; the server clamps a time in the future to its own now. The PWA's REST writes use server time.
- Deletes are tombstones: `deleted_at` on lists and items. Deleting a list tombstones the list and removes its items.

### Conflict rule

**Last edit wins, per item, by edit time.** An incoming item change applies only when its `updatedAt` is newer than the stored one. Example: the shopper checks off milk at 10:00 in a store without signal; at 10:05 the partner, online, re-adds milk. When the shopper reconnects at 10:20 the server keeps milk active, because 10:05 beats 10:00. Arrival order would have checked it off again, which is the wrong answer for a shared list.

Further rules:
- **A deleted list stays deleted.** Changes to its items, or to the list, are dropped. Only the owner can delete; a delete pushed by anyone else is refused and the list comes back on that device.
- **Duplicate active adds merge.** If a new item arrives while an active item with the same normalized name exists in the list, the server stores the new one as a tombstone and keeps the old one (the PWA's rule, made offline-safe). Both devices end up with one "Milk".
- **Lists are not renamed** (no client can rename), so list rows only conflict on delete.
- **Known limit:** a phone clock that runs behind loses ties it should win. Android sets time from the network, so this is minutes at worst; the clamp stops a clock that runs ahead from winning forever.

### Endpoints (new)

`POST /api/sync/push` (bearer token)
```json
{ "deviceId": "uuid", "lists": [{ "id": "uuid", "name": "Weekend", "createdAt": "iso", "deleted": false, "shareEmails": ["ana@example.com"] }],
  "items": [{ "id": "uuid", "listId": "uuid", "name": "Milk", "status": "completed",
              "createdAt": "iso", "updatedAt": "iso", "completedAt": "iso|null", "rev": 3 }] }
```
Lists are applied before items. A list new to the server is shared with exactly its `shareEmails`: the device's default sharing when the list was made there (empty for a list made before signing in), so defaults changed while it waited offline don't apply to it. Every name is stored in the dictionary's spelling (`spellItemName`, `src/lib/itemSpelling.ts`), and an item already on the list under the name as pushed (a "Maka" stored before the spelling rule) counts as the same item. A list holds one item per name: a new item whose name is already on the list (to buy or checked) merges into that item and is stored as a tombstone pointing at it (`items.merged_into`, migration 006), and the newer edit decides the item's state, so an older offline add can't undo a partner's later check and two offline check-offs leave one checked item. `POST /api/lists/:id/items` (the PWA) uses the existing item the same way (putting it back if it was checked) and keeps the request id as a tombstone, so a retried request changes nothing. Each push carries the device's id (`deviceId`, a random id kept by the install) and each item its `rev` (the device's local revision, higher for every edit there). The server keeps the highest `rev` applied per item and device (`item_pushes`, migration 007), so an edit that device already sent is a no-op, however many other devices edited the item since and whatever the device clock says. A later, newer edit pushed under a merged id (its device never saw the merge) updates the surviving item; an exact replay or an older edit changes nothing. Answer: the server's current row for every pushed ID, or `{ "id", "gone": true }` when it does not exist or the account can't see it (for example an item of a list deleted meanwhile). The app overwrites its row with that answer, and clears `dirty` only if `localRev` didn't move while the request was in flight.

`GET /api/sync/changes?since=<cursor>&limit=500` (bearer token). Lists and items are read in one snapshot (repeatable read), so a list is never skipped while its items arrive. A list row tells its owner who it is shared with (`shareEmails`); members get `[]`.
```json
{ "cursor": 1234, "hasMore": false,
  "lists": [{ "id", "name", "ownerId", "ownerName", "createdAt", "deleted", "version", "shareEmails" }],
  "items": [{ "id", "listId", "name", "normalizedName", "categoryKey", "status",
              "createdAt", "updatedAt", "completedAt", "deleted", "version" }] }
```
Rows with `version > since` in lists the account owns or is shared on, oldest first. The app skips rows it has dirty (its pending change is pushed next round and the server decides), and drops a tombstoned list with its items.

`GET/PUT /api/share-settings` and `/api/session` stay as they are. Default sharing edited offline is stored locally with a dirty flag and PUT before the next push; with no local edit, a sync fetches the account's current defaults (at most once a minute; the New list dialog fetches them itself and lets Create wait for them), so a change made on the web reaches the phone before it shares a new list. A PUT the server refuses (400) is marked refused and shown in Settings, and the rest of the sync goes on. Each list carries its own snapshot of the defaults taken when it was made, so the order of those two never decides who sees a list.

### Accounts on the device

- **No account:** everything is local; lists show as "Private list" owned by "You".
- **First sign-in:** every local list and item is pushed and becomes the account's. The server also creates its usual "Groceries" list for a brand new account.
- **Session lost (401):** local data stays and keeps working; Settings says so and offers "Sign in again" with the email prefilled. Signing in as the same account resumes; a different account first clears the old account's data.
- **Sign out:** clears the device. If changes haven't synced yet, the confirmation says how many would be lost.

## Backend changes

All built and tested against the local Docker Postgres only. Migrations run on Railway when the user deploys, not before.

1. **Unit tests on real Postgres.** pg-mem can't run advisory locks, `gen_random_uuid()` or the ID migration, so `tests/store.test.ts` moves to a dedicated test database on the local Docker Postgres, and pg-mem plus the server's `USE_MEM_DB` switch go away.
2. **Migration 004:** UUID IDs for `shopping_lists` and `items` (and the `list_id` columns of `items`, `list_shares`, `list_item_history`), keeping existing rows and their relations; `version` columns with a shared sequence; `deleted_at` tombstones. A test builds the old integer schema with data, migrates, and checks every relation survives.
3. **PWA on UUIDs:** `#/lists/<uuid>` routes, `POST /api/lists` and `POST /api/lists/:id/items` take a client `id`; list queries skip tombstones; list delete becomes a tombstone.
4. **Sessions in Postgres** (`sessions` table, SHA-256 of the token, sliding 7-day expiry) instead of the in-memory map, so a server restart or deploy no longer signs every device out mid-sync.
5. **Sync endpoints** above, and the account-wide `/ws?token=` channel. Every write (REST or sync) notifies the list's owner and members on both channel kinds.

## Test plan

**Server (vitest on local Postgres):** push creates lists and items with client IDs; repeat push is idempotent; last-edit-wins both directions; future timestamps clamped; duplicate active add becomes a tombstone; items for a deleted list come back `gone`; a non-owner delete is refused and the answer restores the list; changes feed filters by access, pages with `hasMore`, and reports tombstones; cursor ordering under concurrent writers; sessions survive a new `AppStore` instance; migration 004 from the integer schema; boundaries (empty push, empty names rejected, non-ASCII names, 120-char names, cursor 0 and beyond the max).

**PWA (Playwright):** the existing flows on UUID routes.

**App unit tests (JVM):** normalization and categories match the TypeScript (shared fixture of names), suggestion ranking, sync merge decisions (dirty skip, `localRev` race, tombstones, `gone`), JSON parsing with non-ASCII text.

**App e2e (`android/e2e/`, Node + adb + uiautomator, Commander's harness):** the device helper refuses a physical phone unless `ON_PHONE=1`; this project uses its own AVD `shoplist` on port 5580 (`emulator-5580`) because the `commander` AVD is often running in another session.
1. Fresh install, no server reachable: create a list, add items (incl. a suggestion and a duplicate), check off, re-add, delete a list; force-stop and relaunch; everything is still there.
2. Sign in through the dev app's test sign-in (the emulator has no Google account): local lists and items appear on the server (checked through the REST API).
3. Live: a second account (default-shared) adds an item through REST; it shows on the device within 2 s.
4. Offline edits: remove `adb reverse`, check off and add items, relaunch the app, restore `adb reverse`; the server converges.
5. Conflict: check off an item offline on the device, re-add it later through REST, reconnect; the item stays active on both sides.
6. Owner deletes a list on the device; the partner's REST view no longer has it.

Screenshots go to `android/e2e/results/` (git-ignored). The user's phone is a final check only after the emulator passes, and only when they aren't using it.

## Order of work

Each step is committed when its checks pass.
1. This plan.
2. Unit tests on real Postgres.
3. Migration 004 + PWA on UUIDs.
4. Sessions in Postgres.
5. Sync endpoints + account-wide channel.
6. Android scaffold: builds, installs and launches on `emulator-5580`.
7. App, local-only: Room, repository, all screens; e2e step 1.
8. App sync: sign-in, SyncEngine, WebSocket, WorkManager; e2e steps 2 to 6.
9. README and CLAUDE.md updated with how to build, run and test the app.
