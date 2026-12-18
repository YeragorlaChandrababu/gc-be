# Identity endpoints (v1)
All paths below are prefixed /api/v1. JSON request bodies; HTTPS required in production. Use Authorization: Bearer <accessToken> for protected routes. Never log tokens or passwords.
| Method | Path | Body / result |
| --- | --- | --- |
| POST | /auth/register | username,email,displayName,password; 202 |
| POST | /auth/verify-email | token; 200 or 400 |
| POST | /auth/resend-verification | email; 202 |
| POST | /auth/login | identifier,password,optional deviceLabel; token pair or 401 |
| POST | /auth/refresh | token (refresh token); token pair or 401 |
| POST | /auth/forgot-password | email; 202 |
| POST | /auth/reset-password | token,password; 200 or 400 |
| GET | /users/me | bearer; own profile |
| GET | /sessions | bearer; own active sessions |
| POST | /auth/logout | bearer; 204 |
| DELETE | /sessions/{id} | bearer; 204 |
| DELETE | /sessions | bearer; 204 |
Token response: accessToken,refreshToken,expiresIn (seconds),tokenType. Errors include code for authentication failures and rate limiting (429). Validation uses Spring HTTP 400 responses. Treat 202 as generic; it does not confirm an account exists. OpenAPI definition and unified validation errors remain pending.
