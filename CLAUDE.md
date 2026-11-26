# Shopping list

Shared shopping lists: live sync between members, hidden completed items with quick re-add, email-code sign-in, default sharing for new lists.

## What exists

- **Web app (PWA):** React 19 + Vite in `src/` (one screen tree in `src/App.tsx`), service worker and manifest in `public/`.
- **Backend:** Express 5 + `ws` + Postgres in `server/` (`index.ts` routes, `store.ts` queries, SQL migrations in `server/migrations/`). Deployed on Railway (`railway.json`); the frontend deploys separately (`VITE_API_URL`).
- **API:** REST under `/api` with a bearer session token (`/api/auth/request-code`, `/api/auth/verify`, `/api/lists`, `/api/lists/:id/items`, `/api/items/:id`, `/api/share-settings`, `/api/session`), and live updates on `/ws?token=&listId=`. `/api/test/*` routes exist for tests only.
- **Tests:** `npm run test:unit` (vitest, pg-mem) and `npm run test:e2e` (Playwright against a local stack and a disposable Postgres container).

Run locally: `npm install`, `npm run db:up`, `npm run migrate`, `npm run dev`. Web on `127.0.0.1:4173`, API on `127.0.0.1:4000`, Postgres on `127.0.0.1:54329` (Docker).

## Goal: a native app

Build a native mobile client that talks to the existing backend's API and WebSocket contract. Change the backend only where a native feature needs it, and keep the PWA working until the user says otherwise.

Prior art on this machine: the Commander Android app, `C:\Projects\ninjatrader-remote\android-app` (Kotlin + Jetpack Compose, OkHttp WebSocket, foreground service, widget, adb/uiautomator e2e in `e2e/`). Its `README.md` and `../docs/native-app-options.md` record the stack choice and the build/test loop. Reuse its Gradle setup and e2e harness patterns rather than starting from scratch.

## Android toolchain (this PC)

- JDK 21: `JAVA_HOME='C:\Program Files\Zulu\zulu-21'`.
- Android SDK: `F:\Android\Sdk`. Set `ANDROID_HOME='F:\Android\Sdk'` explicitly; this PC's default `ANDROID_HOME` points elsewhere. `local.properties` holds `sdk.dir=F:/Android/Sdk` and stays git-ignored.
- AVDs live in `F:\Android\avd` (`ANDROID_AVD_HOME`). Start headless: `F:\Android\Sdk\emulator\emulator.exe -avd <name> -no-window -no-audio -no-boot-anim -no-snapshot-save`. Boots in about 25 s as `emulator-5554`.
- C: is nearly full. Keep SDKs, AVDs, Gradle caches and build output on F:.
- Git Bash: set `MSYS_NO_PATHCONV=1` before `adb shell` commands with `/sdcard` paths.

## Rules

- **Emulator before phone.** Every feature and every debugging run goes to the emulator first. The user's phone is a final check only after the emulator passes, and only when the user isn't using it (check `dumpsys window` → `mCurrentFocus`). The e2e device helper must refuse a physical device unless `ON_PHONE=1`, as Commander's `e2e/device.mjs` does.
- **Done means seen working:** build, install on the emulator, drive the app, screenshot it. Keep screenshots and APKs out of git.
- The Railway backend and production database are live. Don't run migrations, deploys or test-reset routes against them; use the local Docker stack.
