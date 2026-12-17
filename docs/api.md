# API reference (`/v1`)

All bodies are JSON. Bytes are **unpadded base64url** strings. Times are RFC 3339 UTC. IDs are UUIDs; anything a client *creates* (contexts, actions, rewards, completions, redemptions, check-ins) gets a client-chosen UUIDv7 id (`hipuppy_core.newId()`), because the id is bound into the encryption.

Authenticated calls send `Authorization: Bearer <access_token>`. Access tokens last 1 hour; refresh with `/auth/refresh` (refresh tokens rotate on every use; reusing an old one signs that device out).

Errors are `{"error": "<code>", "message": "<english, for logs>"}` with a fitting HTTP status. Show the user the localized `error.<code>` string (falling back to `error.generic`). Codes are listed at the end.

Fields named `sealed_*` are ciphertext made by `hipuppy-core`; the payload shapes are in [`entities.md`](entities.md) and `crates/model/src/payloads.rs`.

## Sign-up and sign-in

Every sign-up ends with an **account bundle**, built by `Vault.accountBundle(username, recoveryCode, extraWraps, termsVersion, platform)`:

```json
{ "username": "jane", "public_identity": {"sign": "…", "enc": "…", "binding": "…"},
  "sealed_identity": "…", "recovery_pk": "…",
  "wraps": [{"unlocker": "recovery", "wrapped": "…"}, {"unlocker": "password", "wrapped": "…"}],
  "age_confirmed": true, "terms_version": 1, "platform": "android" }
```

Every successful sign-in returns a **session**:

```json
{ "access_token": "…", "access_expires_at": "…", "refresh_token": "…", "refresh_expires_at": "…",
  "session_id": "…",
  "keys": { "account_id": "…", "public_identity": {…}, "sealed_identity": "…",
            "wraps": [{"unlocker": "password|passkey|recovery", "credential": null, "wrapped": "…"}] } }
```

Unlock with `Vault.unlock(JSON(keys), unlocker, secret, credential)`, then keep `vault.rootKey()` in the platform keystore so later launches use `Vault.fromRootKey(rootKey, keys.sealed_identity)`.

| Method & path | Body → Response |
|---|---|
| `POST /auth/pow` | `{}` → `{challenge, difficulty}` |
| `POST /auth/password/signup/start` | `{email, registration_request}` → `{ceremony, registration_response, totp: {secret, uri}}` |
| `POST /auth/password/signup/finish` | `{ceremony, registration_upload, totp_code, account}` → session |
| `POST /auth/password/login/start` | `{email, credential_request}` → `{ceremony, credential_response}` |
| `POST /auth/password/login/finish` | `{ceremony, credential_finalization, totp_code, platform}` → session |
| `POST /auth/passkey/signup/start` | `{username, pow_challenge, pow_nonce}` → `{ceremony, options}` (WebAuthn creation options) |
| `POST /auth/passkey/signup/finish` | `{ceremony, credential, account}` → session |
| `POST /auth/passkey/login/start` | `{username}` → `{ceremony, options}` (WebAuthn request options) |
| `POST /auth/passkey/login/finish` | `{ceremony, credential, platform}` → session |
| `POST /auth/oauth` | `{provider: google\|apple, id_token}` or `{provider: discord, code, code_verifier, redirect_uri}`, `platform` → `{status: "signed_in", session}` or `{status: "new_account", ceremony}` |
| `POST /auth/oauth/signup` | `{ceremony, account}` → session |
| `POST /auth/recovery/start` | `{username}` → `{ceremony, challenge}` |
| `POST /auth/recovery/finish` | `{ceremony, signature, platform}` → session (sign with `RecoveryCode.signChallenge`) |
| `POST /auth/refresh` | `{refresh_token}` → `{access_token, access_expires_at, refresh_token, refresh_expires_at}` |
| `POST /auth/logout` | `{}` → `{ok}` |

**Password flow (client):** `PasswordRegistration.start(pw)` → send `request()` → `finish(registration_response)` gives `{message, exportKey}` → wrap with `vault.wrap(PASSWORD, exportKey)` → send `message` as `registration_upload` with the bundle. Login: `PasswordLogin.start(pw)` → `finish(credential_response)` (throws `Unlock` on a wrong password) → send `message` as `credential_finalization` → unlock with `exportKey`. Argon2id runs inside `finish`: call it off the main thread.

**Passkey flow:** solve PoW with `solvePow(challenge)` (background thread), start, run the platform passkey API with the returned `options` (add the PRF extension with `prfSalt()` as `eval.first`), finish. If the authenticator returned PRF output, add a passkey wrap afterwards: `PUT /me/wraps` with `vault.wrap(PASSKEY, prfOutput, credentialIdB64)`.

**OAuth sign-up:** `POST /auth/oauth`; on `new_account`, pick a username, build the bundle, `POST /auth/oauth/signup`.

**New device for an OAuth/passkey-without-PRF account:** sign in, then `Vault.unlockWithRecovery(keysJson, RecoveryCode.parse(text))`. After a recovery sign-in, offer to set a new password (`/me/password/*`) or add a passkey.

## Me

| Method & path | Notes |
|---|---|
| `GET /me` | `{account_id, username, created_at, public_identity, sealed_profile, login: {password, passkeys, oauth[]}}` |
| `DELETE /me` | `{confirm: "<username>"}`. Deletes everything immediately. |
| `PUT /me/username` | `{username}` |
| `PUT /me/profile` | `{sealed_profile}` (`vault.sealProfile(json)`) |
| `GET /me/keys` | key bundle |
| `PUT /me/wraps` / `DELETE /me/wraps` | add/replace a wrap / `{unlocker, credential}` |
| `PUT /me/recovery` | `{recovery_pk, wrap}` rotate the recovery code |
| `POST /me/password/start` → `/finish` | `{registration_request}` → `{ceremony, registration_response}`; `{ceremony, registration_upload, wrap, sign_out_others}` |
| `GET /me/passkeys`, `POST /me/passkeys/start` → `/finish`, `DELETE /me/passkeys/{id}` | add/remove passkeys |
| `POST /me/oauth`, `DELETE /me/oauth/{provider}` | link/unlink |
| `GET /me/sessions`, `DELETE /me/sessions/{id}` | devices |
| `PUT /me/push` / `DELETE /me/push` | `{provider: "fcm"\|"apns"\|"unifiedpush", token}` for this session. For UnifiedPush the token is the https endpoint. |
| `GET /me/notices`, `DELETE /me/notices/{id}` | e.g. `partner_left` |
| `GET /me/blocks`, `PUT/DELETE /me/blocks/{username}` | |
| `GET /me/export` | everything, sealed fields still sealed; decrypt locally |
| `GET /users/{username}` | exact match → `{account_id, username, public_identity}` |

## Requests and contexts

| Method & path | Notes |
|---|---|
| `GET /requests` | pending, both directions: `{id, direction, from_account, from_username, to_account, to_username, from_role, status, sealed_body, created_at}` |
| `POST /requests` | `{to_username, role: "dom"\|"sub" (the role *you* want), sealed_body?}`; seal with `sealBox(their.enc, "request", json)` |
| `POST /requests/{id}/accept` | `{context_id, tz, key_for_me, key_for_them}` from `vault.newContext(id, partnerIdentityJson)` → context |
| `POST /requests/{id}/deny`, `/cancel` | |
| `GET /contexts`, `GET /contexts/{id}` | context (below) |
| `POST /contexts/solo` | `{id, tz, key}` (`newContext(id, null).forMe`) |
| `DELETE /contexts/{id}` | leave: deletes it for both |
| `PUT /contexts/{id}/meta` | `{sealed, base_version}` → `{version}`; 409 `stale` on conflict |
| `PUT /contexts/{id}/tz` | dom only |
| `PUT /contexts/{id}/limits` | sub only, `{sealed, base_version}` |
| `POST /contexts/{id}/limits/ack` | dom only, `{version}` |
| `POST /contexts/{id}/pause`, `/resume` | either member |
| `GET/POST /contexts/{id}/checkins` | `{id, sealed_body}` |

A context:

```json
{ "id": "…", "role": "dom|sub|solo", "dom_id": "…", "sub_id": "…",
  "partner": {"account_id": "…", "username": "john", "public_identity": {…}} | null,
  "status": "active|paused|ended", "tz": "America/Indiana/Indianapolis", "balance": 12,
  "created_at": "…", "paused_at": null,
  "sealed_key": {"enc": "…", "ct": "…", "sig": "…"}, "key_sealer_id": "…",
  "sealed_meta": "…", "meta_version": 3, "sealed_limits": null, "limits_version": 0, "limits_ack_version": 0 }
```

Open the key with `vault.openContext(id, JSON(sealed_key), sealerIdentityJson)` where the sealer is you or the partner (`key_sealer_id`). Cache `ctx.keyBytes()` in the keystore.

## Actions, claims, rewards, ledger

All under `/contexts/{id}`.

| Method & path | Who | Notes |
|---|---|---|
| `GET /actions` | both | `[{id, rule, sealed_body, active, created_at, updated_at, current: {period_key, starts_at, ends_at, count, can_complete}, streak}]` |
| `POST /actions` | dom | `{id, rule, sealed_body}` |
| `PUT /actions/{aid}` | dom | any of `{rule, sealed_body, active}` |
| `DELETE /actions/{aid}` | dom | |
| `GET /actions/{aid}/history` | both | last 60 closed periods `{period_key, outcome, count, delta, closed_at}` |
| `GET /completions?action=&before=&limit=` | both | |
| `POST /completions` | per `rule.marker` | `{id, action_id, sealed_body?, has_proof}` → `{completion, balance, period_count}` |
| `POST /completions/{cid}/void` | dom | `{sealed_reason?}` → `{balance}` |
| `GET /rewards`, `POST /rewards`, `PUT/DELETE /rewards/{rid}` | dom writes | `{id, cost, max_claims?, sealed_body}` |
| `GET /redemptions`, `POST /redemptions` | sub claims | `{id, reward_id, sealed_body?}` → `{redemption, balance}` |
| `POST /redemptions/{rid}/fulfill` / `/decline` | dom | decline refunds; `{sealed_reason?}` |
| `GET /ledger?before=&limit=` | both | `{id, delta, reason, ref_id, sealed_note, created_at}` |
| `POST /ledger` | dom | `{delta, sealed_note?, idempotency_key}` |

In a **solo** context the one member is both dom and sub.

`rule` is plaintext (the server enforces it):

```json
{ "period": {"kind": "weekly", "week_start": "monday"},
  "goal": {"kind": "at_least", "count": 3},
  "per_completion": 2, "period_success": 0, "period_fail": -3,
  "cap_per_period": null, "proof": "optional", "marker": "sub" }
```

`period.kind`: `none`, `daily`, `weekly` (+`week_start`: `monday|sunday|saturday`), `monthly`, `every_n_days` (+`n`, `anchor` date). `goal.kind`: `none`, `at_least`, `at_most` (+`count`). `proof`: `none|optional|required`. `marker`: `sub|dom|either`.

## Push

Pushes are **content-free**: FCM gets a data-only message `{"sync": "1"}`, UnifiedPush gets the body `1`, and APNs gets a generic alert with `loc-key` `push.generic`. The app then syncs (requests, contexts, the open context's actions/claims/redemptions) and shows a local notification built from decrypted data. Pings go to the *other* member after claims, voids, treat claims and their answers, manual points, new tasks or treats, meta/limits edits, check-ins, pause/resume and leaving; requests ping the recipient, and accepts ping the requester. Pings are coalesced per account (20 s).

## Blob relay

1. `POST /blobs/tickets` `{count: 1..10}` → `{tickets: [...]}` (200 a day).
2. `PUT /blobs` with header `x-blob-ticket: <ticket>`, body = `blobSeal(bytes).sealed` (raw bytes) → `{id, delete_token, expires_in_days}`. No session header: don't send one.
3. Put `{id, key, delete_token, mime, len}` in the claim's sealed body (`BlobRef`).
4. `GET /blobs/{id}` → raw bytes → `blobOpen(key, bytes)`. `DELETE /blobs/{id}` with `x-delete-token`.

Strip EXIF/location before sealing. Blobs expire after 30 days.

## Safety

| Method & path | Notes |
|---|---|
| `POST /reports` | `{username?, category, sealed_evidence?}`; categories `harassment, underage, non_consensual, spam, impersonation, illegal, other`; evidence via `sealBox(moderationKey, "report", json)` |
| `GET /moderation-key` | `{key}` (may be null) |

## Error codes

`bad_json, unauthorized, not_found, rate_limited, too_large, internal, bad_username, username_taken, email_taken, bad_email, bad_credentials, bad_totp, totp_reused, ceremony_expired, passkey_failed, bad_pow, age_required, terms_outdated, bad_identity, bad_recovery_key, recovery_required, wrap_required, bad_wrap, bad_opaque, no_password, no_passkeys, last_login_method, passkey_exists, already_linked, provider_disabled, provider_unavailable, bad_token, bad_oauth, self, context_exists, request_exists, not_pending, bad_tz, bad_id, bad_key, dom_only, sub_only, paused, ended, stale, duplicate, inactive, not_your_mark, proof_required, cap_reached, already_voided, sold_out, insufficient_points, not_claimed, bad_delta, bad_rule, too_many, too_long, bad_size, bad_upload, bad_category, confirm_mismatch, banned`.

## Admin API (`/admin/api`)

Cookie-authenticated (`hipuppy_admin`, HttpOnly, SameSite=Strict, path `/admin/api`) after an id.loveh.art sign-in. Call with `credentials: "include"` from the web origin; every POST also needs the header `x-admin: 1`.

| Method & path | Notes |
|---|---|
| `GET /admin/api/login` | redirects to the identity provider; it comes back to `/admin/api/callback`, which sets the cookie and redirects to `<web origin>/admin` |
| `POST /admin/api/logout` | |
| `GET /admin/api/me` | `{sub, name, moderation_key}` (401 when signed out; 503 `admin_disabled` when not configured) |
| `GET /admin/api/stats` | aggregate counts only |
| `GET /admin/api/reports?status=open\|actioned\|dismissed\|any` | `[{id, reported_id, reported_username, reported_banned, category, sealed_evidence, status, created_at, resolved_at, resolved_by}]` |
| `POST /admin/api/reports/{id}/resolve` | `{status: "actioned"\|"dismissed", ban: bool}` |
| `POST /admin/api/accounts/{id}/ban` | `{banned: bool}` |
| `GET /admin/api/audit` | last 500 admin actions |

Evidence is opened in the admin's browser with `ModerationKey.fromSeed(seed).open("report", sealed_evidence)` (wasm core). The seed never reaches the server; `publicKey()` is what goes in `HIPUPPY_MODERATION_KEY`.
