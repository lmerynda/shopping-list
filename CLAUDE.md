# Shopping list

Shared shopping lists: live sync between members, hidden completed items with quick re-add, Sign in with Google, default sharing for new lists.

## What exists

- **Web app (PWA):** React 19 + Vite in `src/` (one screen tree in `src/App.tsx`), service worker and manifest in `public/`.
- **Backend:** Express 5 + `ws` + Postgres in `server/` (`index.ts` routes, `store.ts` queries, migrations in `server/migrations/`: SQL files, plus code migrations registered in `CODE_MIGRATIONS` in `migrate.ts`; each runs once, in name order, in one transaction under the write lock). Every item name the server stores (adds, renames, sync pushes, both item histories) is in the dictionary's spelling (`spellItemName` in `src/lib/itemSpelling.ts`: "Maka" as "Mąka", "Cukeir" as "Cukier"), as the Android app stores it; migration `009_respell_item_names` respelled the names stored before. Deployed on Railway (`railway.json`); the frontend deploys separately (`VITE_API_URL`).
- **API:** REST under `/api` with a bearer session token (`/api/auth/google` takes a Google ID token, `/api/lists`, `/api/lists/:id/items`, `/api/items/:id`, `/api/share-settings`, `/api/session`), the app's sync API (`POST /api/sync/push`, `GET /api/sync/changes?since=&limit=`; protocol in `docs/native-app-plan.md`), "better scan" (`POST /api/scan`, a list photo as the body; the server reads it with Claude, `server/scan.ts`, using `ANTHROPIC_API_KEY`, which lives only in the server env; without it the route answers 503 (`tests/scan-route.test.ts`); the Android app does not offer it yet (`BuildConfig.BETTER_SCAN` is false); `node scripts/stub-claude.mjs` stands in for the Claude API locally) and live updates on `/ws?token=&listId=` (one list, the PWA) or `/ws?token=` (every list of the account, the app). List and item ids are client-generated UUIDs. `/api/test/*` routes exist only when the server starts with `--test-routes` (`npm run dev:server` and the test stacks pass it; production never does). Google sign-in: one web client id (`src/lib/googleClient.ts`, shared by the PWA, the server and the Android app) and an Android client per app (package + signing SHA-1) in the Google Cloud project `groceries-516108`, Google Auth Platform. It is published (In production, since 2026-11-28), so any Google account can sign in; its branding names the home page and `/privacy.html` (`public/privacy.html`), which must stay up. The dev app and the local PWA also offer a test sign-in through `/api/test/login`. `node scripts/sync-smoke.mjs` exercises sync against a running local server.
- **Native Android app:** `android/` (Kotlin + Compose, Room, offline-first sync). Build, emulator and e2e commands are in `android/README.md`.
- **Tests:** `npm run test:unit` (vitest; store tests on a fresh database in the local Docker Postgres) and `npm run test:e2e` (Playwright against a local stack and a disposable Postgres container).

Run locally: `npm install`, `npm run db:up`, `npm run migrate`, `npm run dev`. Web on `127.0.0.1:4173`, API on `127.0.0.1:4000`, Postgres on `127.0.0.1:54329` (Docker).

Playwright's Chromium lives on F:: set `PLAYWRIGHT_BROWSERS_PATH='F:\playwright-browsers'` before `npm run test:e2e` (install once with `npx playwright install chromium`). `test:e2e` ends with `docker compose down -v`, which wipes the local dev database too.

## Goal: a native app

Build a native Android app (Kotlin + Jetpack Compose, like Commander) with the PWA's entire feature set and no extras (no widget, share target or notifications). iPhone users keep the PWA. Keep the PWA working until the user says otherwise.

The app is offline-first: a local database on the device is the source of truth for the UI, and it works fully with local-only storage when the sync service (the existing backend's REST API and `/ws`) can't be reached. Edits made offline survive restarts and sync when the connection returns. Change the backend only where sync needs it.

Prior art on this machine: the Commander Android app, `C:\Projects\ninjatrader-remote\android-app` (Kotlin + Jetpack Compose, OkHttp WebSocket, foreground service, widget, adb/uiautomator e2e in `e2e/`). Its `README.md` and `../docs/native-app-options.md` record the stack choice and the build/test loop. Reuse its Gradle setup and e2e harness patterns rather than starting from scratch.

## Android toolchain (this PC)

- JDK 21: `JAVA_HOME='C:\Program Files\Zulu\zulu-21'`.
- Android SDK: `F:\Android\Sdk`. Set `ANDROID_HOME='F:\Android\Sdk'` explicitly; this PC's default `ANDROID_HOME` points elsewhere. `local.properties` holds `sdk.dir=F:/Android/Sdk` and stays git-ignored.
- AVDs live in `F:\Android\avd` (`ANDROID_AVD_HOME`). This project's AVD is `shoplist`. Run it on port 5580 with its own adb server on port 5039: `ANDROID_ADB_SERVER_PORT=5039 F:\Android\Sdk\emulator\emulator.exe -avd shoplist -port 5580 -no-window -no-audio -no-boot-anim -no-snapshot-save`. It boots as `emulator-5580`. Don't use the `commander` AVD; another project's session runs it, and a second copy refuses to start ("Running multiple emulators with the same AVD"). The default adb server (5037) is shared with other sessions and has hung before. If `shoplist` is locked by a hung instance, use its twin `shoplist-b` on port 5582 (`emulator-5582`).
- The user's phone is paired with wireless debugging and also shows on the 5039 adb server. Always pass `ANDROID_SERIAL`, and leave the phone alone while Trading Commander is being tested on it.
- Build with `bash android/gradle.sh …`, which keeps Gradle caches on F:.
- C: is nearly full. Keep SDKs, AVDs, Gradle caches and build output on F:.
- Git Bash: set `MSYS_NO_PATHCONV=1` before `adb shell` commands with `/sdcard` paths.

## Rules

- **Emulator before phone.** Every feature and every debugging run goes to the emulator first. The user's phone is a final check only after the emulator passes, and only when the user isn't using it (check `dumpsys window` → `mCurrentFocus`). The e2e device helper must refuse a physical device unless `ON_PHONE=1`, as Commander's `e2e/device.mjs` does.
- **Done means seen working:** build, install on the emulator, drive the app, screenshot it. Keep screenshots and APKs out of git.
- **Dev app for work, official app by rollout only** (this project's workflow, not a general one). Groceries Dev (`com.lmerynda.shoppinglist.dev`, amber icon, local stack) is what every change, debugging run and e2e uses, on the emulator and on the phone. Groceries (`com.lmerynda.shoppinglist`, green icon, production API) is the official app: it changes only when the user approves the current work stream, by building `officialRelease` from the approved commit and installing it. Rolling out is an approval step like a push; never do it unasked. Details in `android/README.md`, "Dev and official".
- **Development always runs against the local stack** (local API, local Docker Postgres), for the web app, the native app and every test. Never point dev builds or tests at Railway, and don't ask which to use. The Railway backend and production database are live: no migrations, deploys or test-reset routes against them.
