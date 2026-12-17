# Privacy policy (DRAFT)

> **Draft for review.** This isn't legal advice. Have it reviewed before launch, and fill in every `[bracketed]` item.

_Last updated: [date]_

hi puppy! is run by **[operator name, address]** ("we"). Contact: **[privacy contact email]**. For GDPR purposes we're the controller of the little data we can see.

## The short version

- Everything you write in hi puppy! (task names, notes, treats, pet names, limits, check-ins, your profile) and every photo you send is **encrypted on your device**. We can't read it. Neither can anyone who breaks into our servers.
- We never see or store your password.
- We do see some things we need to run the app, listed below. We don't sell data, show ads, or use trackers or analytics SDKs.
- You can export or delete everything at any time from settings.

## What we can see, and why

| Data | Why | Legal basis (GDPR art. 6) | Kept |
|---|---|---|---|
| Your @username and public keys | so people can find you and encrypt to you | contract | until you delete your account |
| A one-way code derived from your email (not the email itself), or a code derived from your Google/Apple/Discord account id | signing in | contract | until you delete your account |
| Your TOTP secret (encrypted) and passkey public keys | signing in securely | contract | until removed or account deleted |
| Who you're connected with and in which role (dom/sub/solo); timezone; paused/active | running the relationship and its schedule | contract | until either of you leaves |
| Numbers: task schedules, goals, point values, costs, balances, the points history and when things happened | keeping points fair and applying them even when nobody has the app open | contract | until the context ends |
| Encrypted content and photos (unreadable to us) | storing it for you and your partner | contract | content until deleted; photos 30 days |
| Device sessions (platform, when created), push tokens | keeping you signed in, content-free notifications | contract / legitimate interest | until you sign out |
| IP addresses | abuse prevention and rate limiting, in memory only | legitimate interest | not stored |
| Reports you send; account bans | safety | legitimate interest / legal obligation | [period] |
| Confirmation that you're 18+ and which terms version you accepted | legal | legal obligation | until account deleted |

**Special categories.** Content about your sexuality or sex life is end-to-end encrypted, so we don't process it in readable form. Relationship metadata (that two accounts are connected as dom/sub) may still reveal something about you. We process it only to provide the service you asked for, with your explicit consent given at sign-up (art. 9(2)(a)), which you can withdraw by leaving the context or deleting your account.

## Who else gets data

- **Hosting:** [provider, location].
- **Push notifications:** Google (FCM), Apple (APNs), or your chosen UnifiedPush distributor learn only that your device got a ping. Pings contain no content.
- **Sign in with Google/Apple/Discord:** if you choose it, that provider knows you used hi puppy!.
- **Moderation:** when you report someone, the evidence you choose is encrypted to our moderation key and read by our moderators.

[International transfers: describe safeguards if hosting or providers are outside the EEA.]

## Your rights

You can **access and export** your data (settings → export), **correct** it, **delete** your account (settings → delete; immediate, and backups age out within 30 days), **object**, **restrict** processing and **withdraw consent**. You can also complain to your data protection authority. Write to [privacy contact email] for anything the app doesn't do for you.

## Kids

hi puppy! is for adults (18+) only. If we learn an account belongs to someone under 18, we delete it.

## Security

See our public [threat model](../security/threat-model.md) and [cryptography notes](../security/crypto.md). The code is open source (AGPL-3.0): https://github.com/aenriii/hipuppy.

## Changes

We'll tell you in the app before material changes take effect.
