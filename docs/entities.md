# Entities and rules

Plaintext fields are what the server stores and enforces. *Sealed* fields are encrypted by the clients (see [security/crypto.md](security/crypto.md)); their JSON shapes are in `crates/model/src/payloads.rs`, and every one carries a `"v": 1`.

## Account

- An id, a public identity, a sealed identity, ARK wraps, a recovery public key, and one or more sign-in methods (email+password+TOTP, passkeys, Google, Apple, Discord).
- **Sealed profile** (`Profile`): display name, pronouns, bio, species.
- **@username:** 3–20 characters from `a-z 0-9 _ .`. It can't start or end with `.`/`_` or contain two separators in a row. Reserved names and anything containing "hipuppy" are refused. A released name has a 30-day cooldown before anyone else can take it.

## Request → context

A **request** goes from A to @B and says which role A wants (`dom` or `sub`). It may carry a note sealed to B. B can accept, deny or block; A can cancel.

Accepting creates a **context**: one dom, one sub, one shared context key. A pair can have **one context per direction**: Jane can be John's dom in one context and his sub in another. A **solo** context has the same account as dom and sub ("train myself").

| Field | Notes |
|---|---|
| `tz` | IANA timezone; periods follow it. Dom (or solo owner) sets it. |
| `status` | `active` → `paused` ⇄ `active`; leaving deletes the context for both and leaves the partner a `partner_left` notice. |
| `balance` | points; a cache of the ledger sum |
| sealed meta (`ContextMeta`) | points name ("puppy points"), glyph, pet name, dom title, praise phrase, sub species, per-member display profiles. Either member can edit it. Versioned. |
| sealed limits (`Limits`) | the sub's hard limits. Only the sub edits them, and the dom acknowledges each version. |

**Pausing** is instant, and either member can do it. Any period that a pause touches is **forgiven**: no bonus, no penalty. Claims and redemptions are refused while the context is paused.

## Action

What the sub (usually) does. The rule is plaintext; the title, description, notes and reminder times are sealed (`ActionBody`).

| Rule field | Meaning |
|---|---|
| `period` | `none`, `daily`, `weekly` (+ `week_start`), `monthly`, `every_n_days` (+ `n`, `anchor`) |
| `goal` | `none`, `at_least n`, `at_most n`: judged on the count of un-voided claims in a period |
| `per_completion` | points for each claim |
| `period_success` / `period_fail` | points when a period closes and the goal was met / missed |
| `cap_per_period` | max claims per period (optional) |
| `proof` | `none`, `optional`, `required` (a photo) |
| `marker` | who may claim it: `sub`, `dom`, `either` |

Point values are between −100000 and 100000.

**Periods** are civil-calendar windows in the context's timezone, so they're DST-safe: a "day" in spring-forward is 23 hours. Keys look like `d2026-12-17`, `w2026-12-14` (the week's first day), `m2026-12` and `n…`. A background worker closes each finished period **exactly once**, even across restarts. The period that was already running when an action was created or its rule changed is skipped, so nobody is penalized for a week they only got half of.

### Worked examples

**"Shower 3× a week, +2 each, −3 if fewer than 3"**: `weekly(monday)`, `at_least 3`, `per_completion 2`, `period_fail -3`.

| Week | Claims | Per-claim | Close | Net |
|---|---|---|---|---|
| 1 | 4 | +8 | success, 0 | **+8** |
| 2 | 2 | +4 | fail, −3 | **+1** |
| 3 | 0 | 0 | fail, −3 | **−3** |
| 4 (paused Wednesday) | 1 | +2 | forgiven, 0 | **+2** |

**"No more than 2 coffees a day, +1 for staying under"**: `daily`, `at_most 2`, `per_completion 0`, `period_success 1`, `period_fail -2`, `marker either`. 0–2 claims in a day give +1 at midnight, and 3 or more give −2.

**"Write a letter (one-off), +10, photo required"**: `none` period, `none` goal, `per_completion 10`, `proof required`, `cap_per_period 1`.

### Claims (completions)

A claim records the action and period key; its sealed note and photo refs are a `CompletionBody`. It pays `per_completion` right away. The dom can **void** a claim, optionally with a sealed reason. Voiding reverses its points and stops it from counting toward the period's goal. If the period already closed, the close isn't recomputed.

**Streaks** count consecutive successful closed periods.

## Rewards and redemptions

A **reward** has a `cost` and an optional `max_claims` (lifetime). Its title and description are sealed. The sub **claims** it: the points come off immediately, and the claim fails if the balance would go below 0. The dom then **fulfills** the claim, or **declines** it, which refunds the points. Penalties *can* push the balance negative; claiming rewards can't.

## Ledger

Every points change is an append-only row: `delta`, `reason` (`completion`, `void`, `period_success`, `period_fail`, `redemption`, `refund`, `manual`), a reference id, an optional sealed note, and a timestamp. The dom can give or take points manually; each manual entry has an idempotency key, so a retried request doesn't double-count. The balance always equals the ledger sum.

## Check-ins

Aftercare and mood check-ins: a fully sealed `CheckInBody` (mood plus a note) that either member can post.

## Blobs

Encrypted, padded photos, deleted after 30 days. See [security/crypto.md](security/crypto.md#blobs-photos).

## Safety

Blocks (per account, which also stop requests), reports (category plus evidence sealed to the moderation key), and bans (set by an admin, enforced at sign-in and on every request).
