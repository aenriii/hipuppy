# NixOS module for the hi puppy! server.
#
#   imports = [ hipuppy.nixosModules.default ];
#   services.hipuppy = {
#     enable = true;
#     domain = "api.hipuppy.app";
#     webOrigin = "https://hipuppy.app";
#   };
#
# See docs/deploy.md.
self:
{ config, lib, pkgs, ... }:
let
  cfg = config.services.hipuppy;
  inherit (lib) mkOption mkEnableOption mkIf types optionalAttrs;
  secretsDir = "/var/lib/hipuppy-secrets";
  generated = name: file: if file == null then "${secretsDir}/${name}" else file;
  credentials =
    [
      "master_key:${generated "master_key" cfg.masterKeyFile}"
      "opaque_setup:${generated "opaque_setup" cfg.opaqueSetupFile}"
    ]
    ++ lib.optional (cfg.discord.clientSecretFile != null) "discord_client_secret:${cfg.discord.clientSecretFile}"
    ++ lib.optional (cfg.admin.clientSecretFile != null) "admin_client_secret:${cfg.admin.clientSecretFile}"
    ++ lib.optional (cfg.push.fcmServiceAccountFile != null) "fcm_service_account:${cfg.push.fcmServiceAccountFile}"
    ++ lib.optional (cfg.push.apns.keyFile != null) "apns_key:${cfg.push.apns.keyFile}";
in
{
  options.services.hipuppy = {
    enable = mkEnableOption "the hi puppy! API server";

    package = mkOption {
      type = types.package;
      default = self.packages.${pkgs.stdenv.hostPlatform.system}.server;
      defaultText = lib.literalExpression "hipuppy.packages.\${system}.server";
    };

    domain = mkOption {
      type = types.str;
      example = "api.hipuppy.app";
      description = "Public host name of the API. Also the WebAuthn relying party id unless rpId is set.";
    };

    rpId = mkOption {
      type = types.str;
      default = cfg.domain;
      defaultText = lib.literalExpression "config.services.hipuppy.domain";
      description = "WebAuthn relying party id (usually the registrable domain, e.g. hipuppy.app).";
    };

    webOrigin = mkOption {
      type = types.str;
      example = "https://hipuppy.app";
      description = "Origin of the web app (CORS, passkeys, admin redirect).";
    };

    extraOrigins = mkOption {
      type = types.listOf types.str;
      default = [ ];
      description = "Extra WebAuthn origins, e.g. android:apk-key-hash:… for the Android app.";
    };

    port = mkOption {
      type = types.port;
      default = 8787;
    };

    caddy = mkOption {
      type = types.bool;
      default = true;
      description = "Serve the API through Caddy with automatic TLS on `domain`.";
    };

    masterKeyFile = mkOption {
      type = types.nullOr types.path;
      default = null;
      description = ''
        File holding the base64url master key. If null, one is generated on first boot in
        ${secretsDir}. Back it up: it derives the email and OAuth indexes and the TOTP key.
      '';
    };

    opaqueSetupFile = mkOption {
      type = types.nullOr types.path;
      default = null;
      description = ''
        File holding the OPAQUE server setup. If null, one is generated on first boot in
        ${secretsDir}. Losing it signs every password user out for good.
      '';
    };

    powDifficulty = mkOption {
      type = types.ints.between 8 28;
      default = 20;
      description = "Leading zero bits required for passkey sign-up proof of work.";
    };

    blobTtlDays = mkOption {
      type = types.ints.positive;
      default = 30;
    };

    termsVersion = mkOption {
      type = types.ints.positive;
      default = 1;
    };

    moderationKey = mkOption {
      type = types.nullOr types.str;
      default = null;
      description = "Public key (base64url X25519) that report evidence is sealed to.";
    };

    google.clientIds = mkOption { type = types.listOf types.str; default = [ ]; };
    apple.clientIds = mkOption { type = types.listOf types.str; default = [ ]; };
    discord = {
      clientId = mkOption { type = types.nullOr types.str; default = null; };
      clientSecretFile = mkOption { type = types.nullOr types.path; default = null; };
    };

    admin = {
      issuer = mkOption { type = types.nullOr types.str; default = null; example = "https://id.loveh.art"; };
      clientId = mkOption { type = types.nullOr types.str; default = null; };
      clientSecretFile = mkOption { type = types.nullOr types.path; default = null; };
      subjects = mkOption {
        type = types.listOf types.str;
        default = [ ];
        description = "OIDC subjects allowed into the admin panel.";
      };
    };

    push = {
      fcmServiceAccountFile = mkOption {
        type = types.nullOr types.path;
        default = null;
        description = "Google service account JSON with FCM send rights.";
      };
      apns = {
        keyFile = mkOption { type = types.nullOr types.path; default = null; description = "APNs .p8 key."; };
        keyId = mkOption { type = types.nullOr types.str; default = null; };
        teamId = mkOption { type = types.nullOr types.str; default = null; };
        topic = mkOption { type = types.nullOr types.str; default = null; example = "app.hipuppy.ios"; };
        sandbox = mkOption { type = types.bool; default = false; };
      };
    };

    web = {
      enable = mkOption {
        type = types.bool;
        default = cfg.caddy;
        defaultText = lib.literalExpression "config.services.hipuppy.caddy";
        description = "Serve the web app (and /admin) on the host of webOrigin through Caddy.";
      };
      package = mkOption {
        type = types.package;
        default = self.packages.${pkgs.stdenv.hostPlatform.system}.web.overrideAttrs { VITE_API_BASE = "https://${cfg.domain}"; };
        defaultText = lib.literalExpression "hipuppy.packages.\${system}.web, built for https://<domain>";
      };
      appleAppIds = mkOption {
        type = types.listOf types.str;
        default = [ ];
        example = [ "ABCDE12345.app.hipuppy.ios" ];
        description = ''
          "<Team ID>.<bundle id>" of the iOS app, served in
          /.well-known/apple-app-site-association so it can use passkeys for this domain.
        '';
      };
      androidCertFingerprints = mkOption {
        type = types.listOf types.str;
        default = [ ];
        example = [ "AB:CD:...:EF" ];
        description = ''
          SHA-256 fingerprints of the Android app's signing certificates (your upload key
          and, with Play App Signing, Google's), served in /.well-known/assetlinks.json
          so the app can use passkeys for this domain.
        '';
      };
      androidPackage = mkOption {
        type = types.str;
        default = "app.hipuppy";
      };
    };

    memoryMax = mkOption {
      type = types.str;
      default = "512M";
      description = "systemd MemoryMax for the API process.";
    };

    tunePostgres = mkOption {
      type = types.bool;
      default = true;
      description = "Apply Postgres settings sized for a 2 GB / 4 vCPU machine.";
    };

    backup = {
      enable = mkEnableOption "encrypted daily database backups";
      ageRecipient = mkOption {
        type = types.nullOr types.str;
        default = null;
        description = "age public key backups are encrypted to. The private key must not live on this machine.";
      };
      directory = mkOption { type = types.str; default = "/var/backup/hipuppy"; };
      keepDays = mkOption { type = types.ints.positive; default = 30; };
    };
  };

  config = mkIf cfg.enable {
    assertions = [
      { assertion = !cfg.backup.enable || cfg.backup.ageRecipient != null; message = "services.hipuppy.backup needs ageRecipient"; }
      { assertion = !cfg.web.enable || (cfg.caddy && lib.hasPrefix "https://" cfg.webOrigin); message = "services.hipuppy.web needs caddy and an https webOrigin"; }
      {
        assertion = cfg.admin.issuer == null || cfg.admin.subjects != [ ];
        message = "services.hipuppy.admin.subjects must list at least one admin";
      }
    ];

    users.users.hipuppy = { isSystemUser = true; group = "hipuppy"; };
    users.groups.hipuppy = { };

    services.postgresql = {
      enable = true;
      ensureDatabases = [ "hipuppy" ];
      ensureUsers = [ { name = "hipuppy"; ensureDBOwnership = true; } ];
      settings = mkIf cfg.tunePostgres {
        max_connections = 40;
        shared_buffers = "256MB";
        effective_cache_size = "768MB";
        work_mem = "8MB";
        maintenance_work_mem = "64MB";
        wal_buffers = "8MB";
        max_wal_size = "1GB";
        random_page_cost = 1.1;
        effective_io_concurrency = 200;
        max_worker_processes = 4;
        max_parallel_workers = 2;
        max_parallel_workers_per_gather = 1;
        # Statements carry ciphertext; never log them.
        log_min_duration_statement = -1;
        log_statement = "none";
      };
    };

    systemd.services.hipuppy-secrets = mkIf (cfg.masterKeyFile == null || cfg.opaqueSetupFile == null) {
      description = "Generate hi puppy! server secrets on first boot";
      wantedBy = [ "hipuppy.service" ];
      before = [ "hipuppy.service" ];
      unitConfig.ConditionPathExists = "!${secretsDir}/master_key";
      serviceConfig = {
        Type = "oneshot";
        UMask = "0077";
        StateDirectory = "hipuppy-secrets";
        StateDirectoryMode = "0700";
      };
      script = ''
        ${lib.getExe cfg.package} gen-secrets 2>/dev/null | while IFS='=' read -r k v; do
          printf '%s' "$v" > ${secretsDir}/"$k"
        done
      '';
    };

    systemd.services.hipuppy = {
      description = "hi puppy! API";
      wantedBy = [ "multi-user.target" ];
      after = [ "network-online.target" "postgresql.service" ];
      wants = [ "network-online.target" ];
      requires = [ "postgresql.service" ];
      environment = {
        DATABASE_URL = "postgres://hipuppy@localhost/hipuppy?host=/run/postgresql";
        HIPUPPY_LISTEN = "127.0.0.1:${toString cfg.port}";
        HIPUPPY_PUBLIC_URL = "https://${cfg.domain}";
        HIPUPPY_WEB_ORIGIN = cfg.webOrigin;
        HIPUPPY_RP_ID = cfg.rpId;
        HIPUPPY_EXTRA_ORIGINS = lib.concatStringsSep "," cfg.extraOrigins;
        HIPUPPY_BLOB_DIR = "/var/lib/hipuppy/blobs";
        HIPUPPY_BLOB_TTL_DAYS = toString cfg.blobTtlDays;
        HIPUPPY_POW_DIFFICULTY = toString cfg.powDifficulty;
        HIPUPPY_TERMS_VERSION = toString cfg.termsVersion;
        HIPUPPY_GOOGLE_CLIENT_IDS = lib.concatStringsSep "," cfg.google.clientIds;
        HIPUPPY_APPLE_CLIENT_IDS = lib.concatStringsSep "," cfg.apple.clientIds;
        HIPUPPY_TRUST_PROXY = if cfg.caddy then "1" else "0";
        HIPUPPY_DB_CONNECTIONS = "16";
        RUST_LOG = "info,sqlx=warn";
      }
      // optionalAttrs (cfg.moderationKey != null) { HIPUPPY_MODERATION_KEY = cfg.moderationKey; }
      // optionalAttrs (cfg.discord.clientId != null) { HIPUPPY_DISCORD_CLIENT_ID = cfg.discord.clientId; }
      // optionalAttrs (cfg.push.apns.keyFile != null) {
        HIPUPPY_APNS_KEY_ID = cfg.push.apns.keyId;
        HIPUPPY_APNS_TEAM_ID = cfg.push.apns.teamId;
        HIPUPPY_APNS_TOPIC = cfg.push.apns.topic;
        HIPUPPY_APNS_SANDBOX = if cfg.push.apns.sandbox then "1" else "0";
      }
      // optionalAttrs (cfg.admin.issuer != null) {
        HIPUPPY_ADMIN_ISSUER = cfg.admin.issuer;
        HIPUPPY_ADMIN_CLIENT_ID = cfg.admin.clientId;
        HIPUPPY_ADMIN_SUBS = lib.concatStringsSep "," cfg.admin.subjects;
      };
      serviceConfig = {
        ExecStart = "${lib.getExe cfg.package} serve";
        User = "hipuppy";
        Group = "hipuppy";
        LoadCredential = credentials;
        StateDirectory = "hipuppy hipuppy/blobs";
        StateDirectoryMode = "0700";
        Restart = "on-failure";
        RestartSec = 2;
        MemoryMax = cfg.memoryMax;
        TasksMax = 256;
        LimitNOFILE = 16384;

        # Hardening
        NoNewPrivileges = true;
        ProtectSystem = "strict";
        ProtectHome = true;
        PrivateTmp = true;
        PrivateDevices = true;
        PrivateUsers = true;
        ProtectHostname = true;
        ProtectClock = true;
        ProtectKernelTunables = true;
        ProtectKernelModules = true;
        ProtectKernelLogs = true;
        ProtectControlGroups = true;
        ProtectProc = "invisible";
        ProcSubset = "pid";
        RestrictAddressFamilies = [ "AF_INET" "AF_INET6" "AF_UNIX" ];
        RestrictNamespaces = true;
        RestrictRealtime = true;
        RestrictSUIDSGID = true;
        LockPersonality = true;
        MemoryDenyWriteExecute = true;
        RemoveIPC = true;
        CapabilityBoundingSet = "";
        AmbientCapabilities = "";
        SystemCallArchitectures = "native";
        SystemCallFilter = [ "@system-service" "~@privileged" "~@resources" ];
        UMask = "0077";
      };
    };

    services.caddy = lib.mkMerge [ (mkIf cfg.caddy {
      enable = true;
      # No access logs: they'd record IP addresses (see the threat model).
      virtualHosts.${cfg.domain} = {
        logFormat = "output discard";
        extraConfig = ''
          encode zstd gzip
          request_body {
            max_size 11MB
          }
          reverse_proxy 127.0.0.1:${toString cfg.port}
        '';
      };
    })
    (mkIf cfg.web.enable {
      virtualHosts.${lib.removePrefix "https://" cfg.webOrigin} = {
      logFormat = "output discard";
      extraConfig = ''
        root * ${cfg.web.package}
        encode zstd gzip
        # The page carries its own hash-based CSP in a <meta> tag; these are
        # the parts a <meta> tag can't set.
        header {
          Content-Security-Policy "frame-ancestors 'none'; base-uri 'none'; object-src 'none'"
          Strict-Transport-Security "max-age=63072000; includeSubDomains; preload"
          X-Content-Type-Options "nosniff"
          X-Frame-Options "DENY"
          Referrer-Policy "no-referrer"
          Permissions-Policy "camera=(self), geolocation=(), microphone=(), payment=(), usb=()"
          Cross-Origin-Opener-Policy "same-origin"
        }
${lib.optionalString (cfg.web.appleAppIds != [ ]) ''
        handle /.well-known/apple-app-site-association {
          header Content-Type application/json
          respond `${builtins.toJSON { webcredentials.apps = cfg.web.appleAppIds; }}` 200
        }
''}${lib.optionalString (cfg.web.androidCertFingerprints != [ ]) ''
        handle /.well-known/assetlinks.json {
          header Content-Type application/json
          respond `${builtins.toJSON [ {
            relation = [ "delegate_permission/common.get_login_creds" ];
            target = { namespace = "android_app"; package_name = cfg.web.androidPackage; sha256_cert_fingerprints = cfg.web.androidCertFingerprints; };
          } ]}` 200
        }
''}        @immutable path /_app/immutable/*
        header @immutable Cache-Control "public, max-age=31536000, immutable"
        header /index.html Cache-Control "no-cache"
        # The well-known handles above win; everything else is the SPA.
        handle {
          try_files {path} /index.html
          file_server
        }
      '';
      };
    }) ];

    systemd.services.hipuppy-backup = mkIf cfg.backup.enable {
      description = "Encrypted hi puppy! database backup";
      after = [ "postgresql.service" ];
      requires = [ "postgresql.service" ];
      path = [ config.services.postgresql.package pkgs.zstd pkgs.age pkgs.findutils pkgs.coreutils ];
      serviceConfig = {
        Type = "oneshot";
        User = "postgres";
        UMask = "0077";
      };
      script = ''
        set -euo pipefail
        mkdir -p ${cfg.backup.directory}
        out=${cfg.backup.directory}/hipuppy-$(date -u +%Y%m%dT%H%M%SZ).sql.zst.age
        pg_dump --format=plain hipuppy | zstd -q -10 | age -r ${lib.escapeShellArg cfg.backup.ageRecipient} > "$out.tmp"
        mv "$out.tmp" "$out"
        find ${cfg.backup.directory} -name 'hipuppy-*.age' -mtime +${toString cfg.backup.keepDays} -delete
      '';
    };
    systemd.timers.hipuppy-backup = mkIf cfg.backup.enable {
      wantedBy = [ "timers.target" ];
      timerConfig = { OnCalendar = "daily"; RandomizedDelaySec = "1h"; Persistent = true; };
    };
    systemd.tmpfiles.rules = mkIf cfg.backup.enable [ "d ${cfg.backup.directory} 0700 postgres postgres -" ];
  };
}
