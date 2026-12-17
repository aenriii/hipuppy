# Cryptography

All of this lives in `crates/crypto` and reaches the apps through `crates/core` (UniFFI, Android/iOS) and `crates/wasm` (web). The apps never implement crypto themselves.

## Primitives

| Use | Primitive | Crate |
|---|---|---|
| Password auth | OPAQUE (RFC 9807): ristretto255, TripleDH, SHA-512; KSF Argon2id m=64 MiB, t=3, p=1 (client side) | `opaque-ke` 3 |
| Symmetric encryption | XChaCha20-Poly1305, random 24-byte nonce | `chacha20poly1305` |
| Public-key encryption | HPKE (RFC 9180) base mode, DHKEM(X25519, HKDF-SHA256), HKDF-SHA256, ChaCha20-Poly1305 | `hpke` 0.12 |
| Signatures | Ed25519 | `ed25519-dalek` 2 |
| Key derivation | HKDF-SHA256, salt `"hi puppy! v1"`, info = label | `hkdf` |
| Server-side blind indexes | HMAC-SHA256 with length-prefixed parts | `hmac` |
| Proof of work | SHA-256, leading zero bits | `sha2` |

`curve25519-dalek` is built with its portable `serial` backend (see `.cargo/config.toml`).

### Ciphertext format

```
0x01 ‖ nonce (24) ‖ ciphertext ‖ tag (16)        41 bytes of overhead
```

Associated data is built with `Aad`: a domain label followed by length-prefixed parts, so `("a","bc")` and `("ab","c")` never collide.

## Key hierarchy

```
                        ┌───────────── unlockers ─────────────┐
 password ──OPAQUE──► export_key ─┐                            │
 passkey ──PRF(salt)────────────► ├─ HKDF("ark-wrap/<kind>") ─► KEK ──wraps──► Account Root Key (ARK, 32 random bytes)
 recovery code (160 bits) ───────┘                                                    │
                                                                                     ├── seals ─► identity seed (32 bytes)
                                                                                     │              ├─ HKDF("identity/ed25519") ─► Ed25519 signing key
                                                                                     │              └─ HKDF("identity/x25519")  ─► X25519 HPKE key
                                                                                     └── HKDF("profile") ─► profile key (account-private data)

 identity (HPKE) ◄── sealed + signed ── context key (32 random bytes, one per relationship)
                                            └── seals every record in that context
```

- **ARK wraps.** Each wrap is `AEAD(KEK, ARK, aad = ("ark", kind))`. The kind is in both the KEK label and the AAD, so a wrap can't be relabeled. The server stores wraps (at most 12) and the sealed identity, and can open neither.
- **Identity.** The public identity is `{sign, enc, binding}`, where `binding` is an Ed25519 signature over the encryption key. Clients reject identities whose binding doesn't verify.
- **Context keys.** Whoever accepts a request generates the context key, HPKE-seals it to both members with info/aad bound to `(context_id, recipient enc key)`, and signs `(context_id, recipient, enc, ct)`. Opening checks that signature against the sealer, who must be one of the two members.
- **Records.** `AEAD(context_key, json, aad = ("record", context_id, kind, entity_id))`. Entity ids are chosen by the client before encrypting, so the server can't move a ciphertext to another row, kind or context without breaking decryption.
- **Sealed boxes** (request notes, report evidence): an ephemeral HPKE seal to a recipient's `enc` key with a purpose label (`"request"`, `"report"`).

## Recovery code

160 random bits shown as 32 Crockford base32 characters in 8 groups. It unwraps the ARK (`ark-wrap/recovery`). It also derives an Ed25519 key (`HKDF("recovery-auth")`) whose public half the server stores, so recovery sign-in is a challenge signature. The code itself never reaches the server.

## Blobs (photos)

The client strips metadata, then pads with an 8-byte length header to the smallest bucket that fits: 64 KiB, 256 KiB, 1 MiB, 4 MiB or 10 MiB. It encrypts the result under a fresh random key. The key, blob id and delete token travel only inside the encrypted claim. Uploads use single-use tickets and carry no session, so the server doesn't record which account uploaded a blob.

## Safety numbers

Each member's public identity is hashed into a 60-digit number. When the two members compare it, they detect a server that substituted keys.

## Server secrets

A single 32-byte master key (systemd credential) derives:

| Label | Use |
|---|---|
| `server/email-index` | HMAC blind index of normalized emails (the address isn't stored) |
| `server/oauth-index` | HMAC of `(provider, subject)` |
| `server/totp-kek` | AEAD of TOTP secrets (the server must verify codes) |
| `server/pow` | HMAC that makes PoW challenges stateless |

The OPAQUE server setup (an OPRF seed plus a long-term keypair) is a separate credential. Rotating it invalidates every password login, but the recovery code still works.
