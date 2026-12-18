# Deploying

The supported deployment is the NixOS module in this flake. It's sized for **2 GB RAM, 4 vCPU, 50 GB SSD**: the API stays well under 200 MiB, and Postgres is tuned to about 256 MiB of shared buffers. The `checks.x86_64-linux.vm` test boots it on exactly that machine, loads it, and checks memory.

```nix
{
  inputs.hipuppy.url = "github:aenriii/hipuppy";
  outputs = { nixpkgs, hipuppy, ... }: {
    nixosConfigurations.api = nixpkgs.lib.nixosSystem {
      system = "x86_64-linux";
      modules = [
        hipuppy.nixosModules.default
        {
          services.hipuppy = {
            enable = true;
            domain = "api.hipuppy.app";
            rpId = "hipuppy.app";
            webOrigin = "https://hipuppy.app";
            # Lets the apps use passkeys for hipuppy.app (served under /.well-known/).
            web.appleAppIds = [ "<TEAM ID>.app.hipuppy.ios" ];
            web.androidCertFingerprints = [ "<SHA-256 of the upload key>" "<SHA-256 of the Play app signing key>" ];
            extraOrigins = [ "android:apk-key-hash:<base64url sha256 of the signing cert>" ];
            google.clientIds = [ "…apps.googleusercontent.com" ];
            apple.clientIds = [ "app.hipuppy.ios" ];
            discord = { clientId = "…"; clientSecretFile = "/run/agenix/discord"; };
            admin = {
              issuer = "https://id.loveh.art";
              clientId = "hipuppy-admin";
              clientSecretFile = "/run/agenix/hipuppy-admin";
              subjects = [ "<your sub at id.loveh.art>" ];
            };
            moderationKey = "<base64url X25519 public key>";
            # TestFlight and App Store builds use production APNs (sandbox = false).
            push.apns = { keyFile = "/run/agenix/apns.p8"; keyId = "…"; teamId = "<TEAM ID>"; topic = "app.hipuppy.ios"; };
            backup = { enable = true; ageRecipient = "age1…"; };
          };
          networking.firewall.allowedTCPPorts = [ 80 443 ];
        }
      ];
    };
  };
}
```

What it sets up:

- **`hipuppy.service`**: runs as a dedicated system user with a strict systemd sandbox (`ProtectSystem=strict`, no capabilities, syscall filter, `MemoryDenyWriteExecute`, `MemoryMax=512M`). Secrets arrive through `LoadCredential`, never through environment variables or the Nix store.
- **Postgres** with a `hipuppy` database reached through peer auth on the Unix socket, no password. It never logs statements.
- **Caddy** with automatic TLS. Access logs are off.
- **Secrets:** if `masterKeyFile`/`opaqueSetupFile` are unset, `hipuppy-secrets.service` generates them once into `/var/lib/hipuppy-secrets` (mode 0700). **Back these up offline.** Losing `opaque_setup` makes every password login fail for good; affected people can still get in with their recovery code. With agenix/sops, run `hipuppy-server gen-secrets` and point the options at the decrypted files instead.
- **Backups** (optional): a daily `pg_dump` → zstd → `age`, encrypted to a key that must *not* live on the server, kept for 30 days. Blobs aren't backed up; they expire after 30 days anyway.

## Configuration reference

The module sets these for you. When running the binary yourself:

| Variable | Default | |
|---|---|---|
| `DATABASE_URL` or credential `database_url` | | Postgres URL |
| `HIPUPPY_LISTEN` | `127.0.0.1:8080` | |
| `HIPUPPY_PUBLIC_URL` | `http://localhost:8080` | used for redirects |
| `HIPUPPY_WEB_ORIGIN` | `http://localhost:5173` | CORS, passkeys |
| `HIPUPPY_RP_ID` | `localhost` | WebAuthn RP id |
| `HIPUPPY_EXTRA_ORIGINS` | | comma-separated WebAuthn origins |
| `HIPUPPY_BLOB_DIR` / `HIPUPPY_BLOB_TTL_DAYS` | `./.dev/blobs` / 30 | |
| `HIPUPPY_POW_DIFFICULTY` | 20 | leading zero bits |
| `HIPUPPY_GOOGLE_CLIENT_IDS`, `HIPUPPY_APPLE_CLIENT_IDS` | | accepted ID-token audiences |
| `HIPUPPY_DISCORD_CLIENT_ID` + credential `discord_client_secret` | | |
| `HIPUPPY_ADMIN_ISSUER`, `HIPUPPY_ADMIN_CLIENT_ID`, `HIPUPPY_ADMIN_SUBS` + credential `admin_client_secret` | | admin panel |
| credential `fcm_service_account` | | FCM service account JSON |
| `HIPUPPY_APNS_KEY_ID`, `HIPUPPY_APNS_TEAM_ID`, `HIPUPPY_APNS_TOPIC`, `HIPUPPY_APNS_SANDBOX` + credential `apns_key` | | APNs |
| `HIPUPPY_MODERATION_KEY` | | report evidence key |
| `HIPUPPY_TRUST_PROXY` | off | use `X-Forwarded-For` (only behind a proxy you run) |
| `HIPUPPY_TERMS_VERSION` | 1 | bump to make everyone re-accept |
| `HIPUPPY_RATE_LIMIT` | on | |
| `HIPUPPY_DB_CONNECTIONS` | 16 | |

Credentials `master_key` and `opaque_setup` are read from `$CREDENTIALS_DIRECTORY` (systemd) or `$HIPUPPY_SECRETS_DIR`.

## Admin panel (id.loveh.art)

Register a confidential OIDC client with the redirect URI `https://<domain>/admin/api/callback`, and put your subject in `admin.subjects`. Taking someone off the list locks them out on their next request.
