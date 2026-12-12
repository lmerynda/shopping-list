/// <reference types="vitest/config" />
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

export default defineConfig({
  plugins: [react()],
  test: {
    environment: "jsdom",
    setupFiles: "./tests/setup.ts",
    // Creating or dropping a test database on the shared local Postgres container takes 3-6 s; 10 s hooks tripped at random.
    hookTimeout: 60_000,
    // android/e2e/*.test.mjs are node:test files (npm run test:android), not vitest suites.
    exclude: ["tests/e2e/**", "node_modules/**", "android/**"],
  },
  server: {
    host: "127.0.0.1",
    port: 4173,
  },
  preview: {
    host: "127.0.0.1",
    port: 4173,
  },
});
