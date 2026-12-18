# Native identity design
Stable UUID account IDs, distinct player identities, Argon2id credentials, verified email and separately managed account status.
Future access tokens: short-lived signed bearer JWT with issuer, audience, expiry and session ID validation. Refresh tokens: cryptographically random, stored only as hashes, rotated transactionally with replay detection and session revocation. Recovery and email tokens are single-use, expiring and hashed.
Registration and login are not enabled in this foundation commit. Before public availability implement throttling, generic responses, provider-backed email delivery, verification and security integration tests. No default administrator credentials.
