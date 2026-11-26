import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: "./tests/e2e",
  use: {
    baseURL: "http://127.0.0.1:4173",
    headless: true,
  },
  webServer: [
    {
      // Env goes through `env`, not a `VAR=x cmd` prefix: npm and Playwright run commands with cmd.exe on Windows.
      command: "npm run dev:server",
      env: {
        NODE_ENV: "test",
        PORT: "4000",
        DATABASE_URL: "postgresql://shopping:shopping@127.0.0.1:54329/shopping_list",
      },
      port: 4000,
      // Never reuse: a dev server on :4000 isn't in test mode, so the per-test reset would not run.
      reuseExistingServer: false,
      timeout: 60_000,
    },
    {
      command: "npm run dev:client -- --host 127.0.0.1 --port 4173",
      port: 4173,
      reuseExistingServer: !process.env.CI,
      timeout: 60_000,
    },
  ],
});
