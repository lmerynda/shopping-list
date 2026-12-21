# Groceries: native Android app

Kotlin + Jetpack Compose client for the shopping-list backend, with the PWA's feature set. It is offline-first: Room on the device is the source of truth, and the app works fully without an account or a connection. Signing in turns on sync and sharing. Design, sync protocol and conflict rule: [docs/native-app-plan.md](../docs/native-app-plan.md).

## Layout

- `db/`: Room entities (`lists`, `items`, `kv`) and the `Repository`. Every user action is one transaction that marks the row dirty.
- `domain/`: category inference, sorting and suggestion ranking, ported from `src/lib/` and checked against `app/src/test/resources/name-fixture.json`. Item spelling (`ItemSpelling.kt`, `GROCERY_WORDS`) is ported from `src/lib/itemSpelling.ts` and checked against `app/src/test/resources/spelling-fixture.json` (`ItemSpellingFixtureTest`). Regenerate both fixtures with `npx tsx android/tools/gen-name-fixture.mjs` after changing `src/lib/categories.ts` or `src/lib/itemSpelling.ts`, then make the Kotlin agree.
- `sync/`: `SyncApi` (REST over OkHttp), `SyncMerge` (pure merge decisions), `SyncEngine` (push, pull, account-wide WebSocket, network callback, WorkManager job, sign-in and sign-out).
- `scan/`: reading a photo of a written list with ML Kit text recognition, on the device; `domain/ScanCleanup.kt` turns the lines into items (a "2x" or "(!)" written away from its item joins its row, notes dropped, "2x" read as a quantity), and `domain/ScanVocabulary.kt` checks each name against the shopper's own past items first (the device's item dictionary and every name on the lists synced to it, so items added in the PWA, on another device or by other members count too) and a Polish and English grocery dictionary after: a similarity score (Damerau-Levenshtein over the longer word, Polish letters and case ignored, lookalike letters such as M/W or U/O and a lost or added I at half cost) of at least 0.72 snaps a misreading to the word ("WAKA" to "MĄKA", shown as "Read as …"), and so does a score of at least 0.55 that beats the runner-up by 0.14 and is no shorter than the reading ("EDUA" to "CEBULA": the vocabulary is closed, so a reading near only one word is that word). Own items are tried alone first, the runner-up taken among them only, so dictionary words don't crowd them out; only when none snaps does the dictionary rule run, its runner-up over everything known (two near-tied own items snap to neither). A dictionary word at 0.72 or more that is closer than the own item wins ("MLEKO" stays MLEKO for a shopper who has only "Mleczko"). The price is that a word in neither list near only one own item snaps to it ("klej" to Olej). Anything else stays as read and is marked "?". Whatever the name settles on then gets the dictionary's spelling where it is plainly a dictionary word mistyped (`domain/ItemSpelling.kt`: Polish letters stripped, "Maka" to "Mąka", or one swap of neighbouring letters in a word of four or more, "Cukeir" to "Cukier"; a dictionary word is never changed and changed, lost or added letters never count, since that is how Polish inflects). The app stores every added name in that spelling too and respells the device's item dictionary at start; items already on lists keep their names. "Read as …" shows only when the reading differs beyond case ("OLEJ" taken as "Olej" doesn't say it, "MAKA" as "Mąka" does). Every item keeps the place of its line, and `findUnreadSpots` marks where the phone read nothing: a step between two rows of more than 1.6 times the usual step (the lower quartile), from four rows on; on the five recorded readings that is every lost line and nothing else. The review shows each row beside its strip of the photo and a row to type into for each spot; one left empty is not added. It cannot see a lost first or last line or a lost "2x" (the strip still shows the handwriting), it shows one spot however many lines a gap held, and a space left on purpose is a false spot, removed with one tap. A line opening with "zakupy", "lista" or "shopping" is a heading and is dropped. ML Kit's Latin recognizer has no language or handwriting setting, and grayscale or contrast filtering didn't read the fixtures any better, so the correction happens after recognition. On the field photo behind `scan-readings/field-whiteboard.json` ML Kit returned no line for MASŁO, POMIDORY or a far "2x" at all, and still read nothing there from crops, contrast-stretched, thresholded, blurred or rescaled copies, so the app runs no second pass. Every build, the official release app included, logs each raw reading as one JSON line (tag ScanReading: the lines ML Kit read with their boxes and confidence, and the rows the review opened with) and saves the same JSON in the app's external files (`scan/PhotoReader.kt` `scanPhotoDir`, `scan/ScanReadingFile.kt`): beside the camera photo under its name (`scan-<time>.jpg` and `scan-<time>.json`), or as `scan-<time>.json` alone for a photo picked from the gallery, which is read in place. Only the last scan is kept there. A phone's log buffer drops the logcat line within minutes, the file stays until the next scan. To turn a field misread into a fixture, `adb pull /sdcard/Android/data/com.lmerynda.shoppinglist/files/scans/` (`com.lmerynda.shoppinglist.dev` for the dev app) gets photo and reading together; save the `.json` in `app/src/test/resources/scan-readings/` and add the expected items to `ScanReadingsTest`. Commit the photo (`tests/fixtures/`) only when it is a drawn fixture, never a field photo: field scans are kept as readings only. The official app takes the model from Play services; the dev app bundles it, because the emulator image has no Play Store and Play services fetches models only through it.
- `ui/`: Home, List, Scan review, Settings and Sign-in screens, plus the PWA palette in light and dark.

## Dev and official

Two apps install side by side, so experiments never touch the app in daily use:

| | Groceries Dev | Groceries (official) |
|---|---|---|
| Package | `com.lmerynda.shoppinglist.dev` | `com.lmerynda.shoppinglist` |
| Gradle variant | `devDebug` | `officialRelease` |
| Server | local stack, `http://127.0.0.1:4000` through `adb reverse tcp:4000 tcp:4000` | production, `https://api.groceries.lmerynda.com` |
| Icon | amber | green |

All work, debugging and every e2e run use Groceries Dev. The official app changes only by a rollout, once the user approves the current work stream: build `officialRelease` from the approved commit and install it on the phone. A rollout that needs backend changes (new routes or migrations) needs the production backend deployed first, which is its own approval. The official build is signed with its release key, kept outside the repo in `F:\keys\groceries\` (`release.jks` and `release.properties`, with a copy in `F:\keys\groceries-backup\`). `local.properties` names it with `release.signing=F:/keys/groceries/release.properties`; without that line `officialRelease` builds unsigned. Losing the key means the installed app can only be replaced by uninstalling it, which loses its unsynced edits.

## Build

```bash
bash android/gradle.sh assembleDevDebug testDevDebugUnitTest
bash android/gradle.sh assembleOfficialRelease   # rollouts only
```

`gradle.sh` pins JDK 21, the SDK at `F:\Android\Sdk` and `GRADLE_USER_HOME=F:\Android\gradle-home`, so nothing lands on C:. APKs: `app/build/outputs/apk/dev/debug/app-dev-debug.apk` and `app/build/outputs/apk/official/release/`.

## Emulator

This project has its own AVD, `shoplist` (Pixel 7, Android 36). It runs on port 5580 and is served by its own adb server on port 5039, so it doesn't collide with the `commander` AVD or with other sessions on the default adb server:

```bash
export ANDROID_AVD_HOME='F:\Android\avd' ANDROID_ADB_SERVER_PORT=5039
F:/Android/Sdk/emulator/emulator.exe -avd shoplist -port 5580 -no-window -no-audio -no-boot-anim -no-snapshot-save
```

`shoplist-b` is an identical twin AVD (same image, device and data size) for when `shoplist` is locked. On 2026-11-26 the `shoplist` guest stopped answering `adb shell` and its console, and its qemu process would not exit even when force-stopped, which keeps the AVD locked. Run the twin on port 5582 (`-avd shoplist-b -port 5582`, as `emulator-5582`) and set `ANDROID_SERIAL=emulator-5582`.

The emulator registers with every adb server on the PC. Another project's harness that picks "the only emulator" can still grab `emulator-5580` when its own emulator is down. This happened once on 2026-11-25, when Commander's e2e drove it.

## Test

- JVM unit tests: `bash android/gradle.sh testDevDebugUnitTest`. They cover categories, suggestions, validation, sync JSON parsing and merge decisions.
- Device guard: `node --test android/e2e/device.test.mjs`. A physical phone is refused unless `ON_PHONE=1`.
- Local-only e2e, with no server: `ANDROID_ADB_SERVER_PORT=5039 ANDROID_SERIAL=emulator-5580 node android/e2e/local.mjs`
- Sync e2e: start the local stack first (`npm run db:up`, then `npm run dev:server`), then run `ANDROID_ADB_SERVER_PORT=5039 ANDROID_SERIAL=emulator-5580 node android/e2e/sync.mjs`. It checks:
  - local lists upload at sign-in, through the dev app's test sign-in (Google needs an account on the device, so it is checked by hand on the phone);
  - default sharing set on the device works;
  - a partner's API edit shows up live (about 2 s, including uiautomator polling);
  - offline edits survive a force-stop and sync later;
  - last edit wins;
  - an owner's delete reaches the partner;
  - a lost session keeps local data, says "Sync paused" on Home, signs in again only as the same account, and resyncs;
  - sign-out clears the device.
- Members e2e, also on the local stack: `ANDROID_ADB_SERVER_PORT=5039 ANDROID_SERIAL=emulator-5580 node android/e2e/members.mjs`. It checks:
  - the new-list dialog refuses blank and 81-character names and takes 80;
  - sign-in refuses an implausible email and an incomplete code, submits on the 6th character, shows the wrong-code error at the code field, and both "Send a new code" and "Change email" start the next code empty;
  - default sharing refuses implausible emails, keeps one row per address whatever the case, and syncs a removal;
  - someone else's shared list appears live, with non-ASCII names intact and creation order kept within a category ("Item 2", "Item 10", "Item 1");
  - a member has no list menu (deleting is the only list action, and only the owner may);
  - check-offs and re-adds travel both ways live;
  - item names refuse blank and 121 characters, and 120 syncs in full;
  - the partner's delete removes the list from the member's screen with "… was deleted by its owner", leaving no unsynced rows;
  - sign-out always asks; with an unsynced edit it says what will be lost and offers "Sign out anyway"; Cancel keeps the account; signing out empties the item dictionary;
  - signing in again in the same app run stays on the sign-in screen.
- Scan e2e, on the local stack: `ANDROID_ADB_SERVER_PORT=5039 ANDROID_SERIAL=emulator-5580 node android/e2e/scan.mjs`. It puts `tests/fixtures/marker-board.jpg` (black marker on a whiteboard, drawn by `node tests/fixtures/gen-marker-board.mjs`: a heading, "2x" far to the right of JAJKA, uneven capitals, and BATERIE AA, which the dictionary lacks) in the gallery, picks it in the system photo picker and checks the review: the nine items exactly as written though ML Kit misreads six of them, JAJKA at 2, no heading, BATERIE AA kept and marked "?", no unread spots. It steps a quantity and adds the items. Then it signs in, scans `tests/fixtures/whiteboard-list.jpg`, checks the same nine items come back and that the review offers no better scan. Last it scans `tests/fixtures/gap-board.jpg` (same generator), where ML Kit loses CYTRYNY and a space is left empty: "7 items, 2 spots not read", the lost line typed into its spot, the false spot removed, eight items added. Better scan (Claude on the server, `POST /api/scan`) is off in both apps (`BuildConfig.BETTER_SCAN`, set once in `defaultConfig`) until the server gets an `ANTHROPIC_API_KEY`; turning it back on means setting that flag to true and putting the better-scan half back in the e2e.
- What scans get wrong: when the shopper adds a scan's items, the app keeps the photo, the reading and the review as they left it (`files/scan-history/`, the last 100, `ScanHistory.kt`): a renamed item is a misreading, a filled spot or an added line a missed one, a removed row a false one. They stay on the phone; signing out deletes them. `npx tsx scripts/scan-trial.ts collect <folder>` copies the new ones over adb (official app; `--dev` for the dev app; `ADB`, `ANDROID_SERIAL` and `ANDROID_ADB_SERVER_PORT` choose the device), and `npx tsx scripts/scan-trial.ts score <folder>` prints every line, the totals, what they say about Claude's paid reads, and the corrections by frequency. The folder must be outside the repo. A collected `.json` works as a `scan-readings` fixture as it is.
- Everything above in one go, local stack running: `ANDROID_ADB_SERVER_PORT=5039 ANDROID_SERIAL=emulator-5580 npm run test:android`.

Typing goes through `adb shell input text`, which drops characters from long strings, so `typeText` sends 8 characters at a time and checks each piece. Compose fields ignore `KEYCODE_MOVE_END`, so `clearText` deletes in both directions. uiautomator lists only what is on screen, so the tests close the keyboard before looking for rows it covers.

The e2e drives Groceries Dev only and never the official app. Screenshots go to `android/e2e/results/`, which git ignores.
