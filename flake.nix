{
  description = "hi puppy! — an end-to-end encrypted, cutesy accountability app for queer folks";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
    fenix = {
      url = "github:nix-community/fenix";
      inputs.nixpkgs.follows = "nixpkgs";
    };
    crane.url = "github:ipetkov/crane";
  };

  outputs = { self, nixpkgs, fenix, crane, ... }:
    let
      systems = [ "x86_64-linux" "aarch64-linux" "aarch64-darwin" ];
      forAll = f: nixpkgs.lib.genAttrs systems (system: f system);
      pkgsFor = system: import nixpkgs {
        inherit system;
        config = {
          allowUnfree = true;
          android_sdk.accept_license = true;
        };
      };
      toolchainFor = system:
        let f = fenix.packages.${system};
        in f.combine [
          f.stable.cargo
          f.stable.rustc
          f.stable.clippy
          f.stable.rustfmt
          f.stable.rust-src
          f.stable.rust-analyzer
          f.targets.aarch64-linux-android.stable.rust-std
          f.targets.armv7-linux-androideabi.stable.rust-std
          f.targets.x86_64-linux-android.stable.rust-std
          f.targets.wasm32-unknown-unknown.stable.rust-std
        ];
    in
    {
      packages = forAll (system:
        let
          pkgs = pkgsFor system;
          craneLib = (crane.mkLib pkgs).overrideToolchain (toolchainFor system);
          server = pkgs.callPackage ./nix/server.nix { inherit craneLib; };
          web = pkgs.callPackage ./nix/web.nix { inherit craneLib; };
        in
        {
          inherit server web;
          default = server;
        });

      devShells = forAll (system:
        let
          pkgs = pkgsFor system;
          rust = toolchainFor system;
          common = with pkgs; [
            rust
            pkg-config
            openssl
            sqlx-cli
            cargo-nextest
            cargo-deny
            cargo-audit
            postgresql_17
            process-compose
            oha
            jq
            just
          ];
        in
        {
          default = pkgs.mkShell {
            packages = common;
            shellHook = ''
              export HIPUPPY_ROOT="$PWD"
              export PGDATA="$PWD/.dev/pg"
              export PGHOST="$PWD/.dev/sock"
              export DATABASE_URL="postgres://hipuppy@localhost/hipuppy?host=$PGHOST"
            '';
          };

          android =
            let
              android = pkgs.androidenv.composeAndroidPackages {
                platformVersions = [ "36" ];
                buildToolsVersions = [ "36.0.0" "35.0.0" ];
                includeNDK = true;
                ndkVersions = [ "28.2.13676358" ];
                includeEmulator = false;
                includeSystemImages = false;
              };
              sdk = "${android.androidsdk}/libexec/android-sdk";
            in
            pkgs.mkShell {
              packages = common ++ (with pkgs; [ jdk21 gradle cargo-ndk android.androidsdk ]);
              ANDROID_HOME = sdk;
              ANDROID_SDK_ROOT = sdk;
              ANDROID_NDK_HOME = "${sdk}/ndk-bundle";
              JAVA_HOME = pkgs.jdk21.home;
              GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdk}/build-tools/36.0.0/aapt2";
              shellHook = ''
                echo "sdk.dir=${sdk}" > android/local.properties 2>/dev/null || true
              '';
            };

          web = pkgs.mkShell {
            packages = common ++ (with pkgs; [ nodejs_22 pnpm wasm-pack wasm-bindgen-cli binaryen ]);
          };
        });

      nixosModules.default = import ./nix/module.nix self;

      checks.x86_64-linux = {
        server = self.packages.x86_64-linux.server;
        vm = import ./nix/test.nix { inherit self; pkgs = pkgsFor "x86_64-linux"; };
      };

      formatter = forAll (system: (pkgsFor system).nixfmt-rfc-style);
    };
}
