import { GOOGLE_CLIENT_ID } from "../src/lib/googleClient.js";
import { createRemoteJWKSet, jwtVerify, type JWTVerifyGetKey } from "jose";

export { GOOGLE_CLIENT_ID };

const googleKeys = createRemoteJWKSet(new URL("https://www.googleapis.com/oauth2/v3/certs"));

export type GoogleIdentity = { email: string; name: string | null };

/**
 * Checks a Google ID token (signature, issuer, audience, expiry) and returns the verified address it names.
 * Throws when the token isn't valid for this app or its address isn't verified.
 */
export async function verifyGoogleIdToken(
  idToken: string,
  options: { keys?: JWTVerifyGetKey; audience?: string } = {},
): Promise<GoogleIdentity> {
  const { payload } = await jwtVerify(idToken, options.keys ?? googleKeys, {
    issuer: ["https://accounts.google.com", "accounts.google.com"],
    audience: options.audience ?? GOOGLE_CLIENT_ID,
  });
  if (typeof payload.email !== "string" || payload.email_verified !== true) {
    throw new Error("The Google account has no verified email address");
  }
  const name = typeof payload.name === "string" && payload.name.trim() ? payload.name.trim().slice(0, 80) : null;
  return { email: payload.email, name };
}
