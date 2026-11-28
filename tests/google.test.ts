import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT, type JWTPayload } from "jose";
import { beforeAll, describe, expect, test } from "vitest";
import { GOOGLE_CLIENT_ID, verifyGoogleIdToken } from "../server/google";

// Google's keys replaced by a local pair: the same checks, run on tokens this test signs.
let sign: (payload: JWTPayload, options?: { expires?: string; key?: CryptoKey }) => Promise<string>;
let keys: ReturnType<typeof createLocalJWKSet>;
let strangerKey: CryptoKey;

beforeAll(async () => {
  const pair = await generateKeyPair("RS256");
  strangerKey = (await generateKeyPair("RS256")).privateKey;
  keys = createLocalJWKSet({ keys: [{ ...(await exportJWK(pair.publicKey)), kid: "k1", alg: "RS256" }] });
  sign = (payload, options = {}) =>
    new SignJWT(payload)
      .setProtectedHeader({ alg: "RS256", kid: "k1" })
      .setIssuedAt()
      .setExpirationTime(options.expires ?? "1h")
      .sign(options.key ?? pair.privateKey);
});

const valid = { iss: "https://accounts.google.com", aud: GOOGLE_CLIENT_ID, email: "Shopper@Gmail.com", email_verified: true, name: "Łucja Ü" };

describe("verifyGoogleIdToken", () => {
  test("returns the verified address and the account's name", async () => {
    expect(await verifyGoogleIdToken(await sign(valid), { keys })).toEqual({ email: "Shopper@Gmail.com", name: "Łucja Ü" });
  });

  test("accepts Google's issuer without the scheme and a token without a name", async () => {
    const token = await sign({ ...valid, iss: "accounts.google.com", name: "  " });
    expect(await verifyGoogleIdToken(token, { keys })).toEqual({ email: "Shopper@Gmail.com", name: null });
  });

  test("cuts a long name to 80 characters", async () => {
    const identity = await verifyGoogleIdToken(await sign({ ...valid, name: "x".repeat(200) }), { keys });
    expect(identity.name).toHaveLength(80);
  });

  test.each([
    ["another app's token", { ...valid, aud: "someone-else.apps.googleusercontent.com" }],
    ["another issuer", { ...valid, iss: "https://evil.example.com" }],
    ["an unverified address", { ...valid, email_verified: false }],
    ["no address", { ...valid, email: undefined }],
  ])("refuses %s", async (_name, payload) => {
    await expect(verifyGoogleIdToken(await sign(payload), { keys })).rejects.toThrow();
  });

  test("refuses an expired token", async () => {
    await expect(verifyGoogleIdToken(await sign(valid, { expires: "-1m" }), { keys })).rejects.toThrow();
  });

  test("refuses a token signed with a key that isn't Google's", async () => {
    await expect(verifyGoogleIdToken(await sign(valid, { key: strangerKey }), { keys })).rejects.toThrow();
  });

  test("refuses something that isn't a token", async () => {
    await expect(verifyGoogleIdToken("not-a-token", { keys })).rejects.toThrow();
    await expect(verifyGoogleIdToken("", { keys })).rejects.toThrow();
  });
});
