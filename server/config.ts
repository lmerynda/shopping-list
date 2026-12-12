function requireEnv(name: string, value: string | undefined) {
  if (!value) {
    throw new Error(`Missing required environment variable: ${name}`);
  }

  return value;
}

function resolveDatabaseUrl() {
  if (process.env.DATABASE_URL) {
    return process.env.DATABASE_URL;
  }

  const nodeEnv = process.env.NODE_ENV ?? "development";
  if (nodeEnv === "development" || nodeEnv === "test") {
    return "postgresql://shopping:shopping@127.0.0.1:54329/shopping_list";
  }

  return requireEnv("DATABASE_URL", process.env.DATABASE_URL);
}

function createAllowedOriginRegex() {
  if (!process.env.CLIENT_ORIGIN_REGEX) {
    return null;
  }

  return new RegExp(process.env.CLIENT_ORIGIN_REGEX);
}

function normalizeEnvValue(value: string | undefined) {
  if (!value) {
    return undefined;
  }

  const trimmed = value.trim();
  if (
    (trimmed.startsWith('"') && trimmed.endsWith('"')) ||
    (trimmed.startsWith("'") && trimmed.endsWith("'"))
  ) {
    return trimmed.slice(1, -1);
  }

  return trimmed;
}

export const config = {
  nodeEnv: process.env.NODE_ENV ?? "development",
  port: Number(process.env.PORT ?? 4000),
  clientOrigin: process.env.CLIENT_ORIGIN ?? "http://127.0.0.1:4173",
  clientOriginRegex: createAllowedOriginRegex(),
  databaseUrl: resolveDatabaseUrl(),
  // /api/test/* exist only when the server is started with --test-routes (npm run dev:server and the test
  // stacks); production's start command never passes it.
  testRoutes: process.argv.includes("--test-routes"),
  // "Better scan" (POST /api/scan) calls Claude with this key; without it the route answers 503. Server-side only.
  anthropicApiKey: normalizeEnvValue(process.env.ANTHROPIC_API_KEY),
};
