# Threat model

The design goal: **if our database, blob storage and backups leak in full, the leak is close to useless.** No passwords, and no words or photos anyone wrote. Only metadata remains, and it's listed below.

## What the server can see

| Data | Server sees it? | Why |
|---|---|---|
| Passwords | **Never.** OPAQUE, so not even a hash leaves the device. | |
| Email address | No: only an HMAC blind index | lookup at login |
| TOTP secret | Yes, encrypted with a server key | the server has to check codes |
| Usernames | Yes | people find each other by @name |
| Who is in a relationship with whom, and who is dom/sub | Yes | requests and access control |
| Context timezone, paused/active, created times | Yes | the period engine runs on the server |
| Action **rules** (period, goal count, point values, proof required) | Yes | the server closes periods and applies penalties while nobody has the app open |
| Points balances and the ledger (numbers, reasons, timestamps) | Yes | points must be authoritative and unforgeable by either member |
| When claims happen and whether they had proof | Yes | |
| Action titles, descriptions, notes, reward names, pet names, praise, limits, check-ins, profiles, request notes | **No**: end-to-end encrypted | |
| Photos | **No**: encrypted, padded, not linked to an account or claim at rest | |
| Report evidence | Only the moderation key holder (admin browser) | |
| Push tokens, and when a device gets pinged | Yes; providers (Google, Apple, your UnifiedPush distributor) see only that a ping happened | pushes carry no content |
| IP addresses | Transiently (rate limiting, logs at `info` don't include them) | |

## Attackers and what they get

**Full database + blob dump (the goodpuppy scenario).** Usernames, the relationship graph, numeric rules, balances and timing. Nothing readable about *what* anyone is doing, and no passwords to crack or reuse. Cracking a password offline is impossible without the OPAQUE server key. With that key, each guess still needs a full OPAQUE run with 64 MiB Argon2id, and the attacker would also need to know the email.

**Malicious or compromised server operator (live).** Can do everything above, plus:
- See IPs and request timing.
- Serve a **different public key** for your partner, so a context key gets sealed to the operator. Defense: safety numbers. Signed context keys stop the server from forging a sealer, but they don't stop a key substitution at request time.
- Withhold or delay data, refuse service, or roll back state.
- For the web app only: serve modified JavaScript that steals keys. This is inherent to web E2EE. The native apps don't have this problem, so treat the web app as convenience, not as the high-assurance client.

**Your partner.** Can read everything in the shared context, by design. Leaving a context deletes it for both members. That doesn't erase what your partner already saw or screenshotted.

**Someone with your unlocked phone.** Sees what the app shows. App lock is planned (shelved for MVP).

**Stranger harassment.** Only exact-@username lookup, no search or listing. Requests can be denied or blocked. Report and block are on every partner screen. PoW plus rate limits slow mass signups.

## Known gaps (MVP)

- **No OAuth nonce** in native Google/Apple sign-in. A stolen, still-valid ID token for this app's audience could be replayed within its lifetime.
- **Blob unlinkability holds only at rest.** A live attacker can correlate an upload's timing with the claim that follows it.
- **UnifiedPush endpoints** are URLs the server POSTs to. We accept only https on port 443 with a public-looking host name, but a hostile DNS record could still point one at an internal address. Run the server where its outbound traffic can't reach anything sensitive.
- **Metadata is visible** (table above). We chose authoritative points over metadata privacy.
- **Key substitution** is only detected if people compare safety numbers.
- **No forward secrecy** for context data: a leaked context key decrypts that context's history. Records are long-lived shared state, not messages.
- **Account deletion** removes data from the live database immediately. Backups age out within 30 days.
- **Losing every device and the recovery code** means the data is gone. Nobody, including us, can restore it.
