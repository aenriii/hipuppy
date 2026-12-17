# hi puppy!

A cozy, queer, **end-to-end encrypted** accountability app for doms, subs and anyone training themself.

A dom sets tasks ("shower 3× a week", "drink water daily") and treats to earn. The sub checks things off, sometimes with a photo, and gets points to spend on treats. Missed goals can cost points. You can pause instantly, set hard limits, do aftercare check-ins, or leave whenever you want.

**Everything you write and every photo you send is encrypted on your device.** The server never sees your password (OPAQUE). It can't read your task names, notes, rewards, pet names or photos, and neither can anyone who steals its database. The [threat model](docs/security/threat-model.md) lists exactly what the server *can* see.

## Layout

| Path | |
|---|---|
| `crates/model` | domain types, rules, the period engine |
| `crates/crypto` | the whole protocol: OPAQUE, keys, HPKE, records, blobs |
| `crates/db`, `crates/api`, `crates/server` | Postgres, the axum API, the binary |
| `crates/core`, `crates/wasm` | the client core for Android/iOS (UniFFI) and web (wasm) |
| `android/`, `ios/`, `web/` | apps |
| `i18n/` | hand-written copy; `cargo xtask i18n` generates platform files |
| `themes/` | themepacks (Catppuccin built in) |
| `nix/` | server package, NixOS module, VM test |
| `docs/` | [API](docs/api.md), [entities](docs/entities.md), [crypto](docs/security/crypto.md), [threat model](docs/security/threat-model.md), [setup](docs/dev/setup.md), [deploy](docs/deploy.md) |

## Quick start

```sh
nix develop
scripts/dev-db.sh start
cargo test --workspace
scripts/dev-server.sh
```

## License

[AGPL-3.0-or-later](LICENSE), with an [app store exception](COPYING.exceptions).
