# The web app: the wasm core (crane) + the SvelteKit static build (pnpm).
{ lib, stdenv, craneLib, nodejs_22, pnpm_12, fetchPnpmDeps, pnpmConfigHook, wasm-bindgen-cli, binaryen }:
let
  wasmSrc = lib.fileset.toSource {
    root = ../.;
    fileset = lib.fileset.unions [ ../Cargo.toml ../Cargo.lock ../.cargo ../crates ];
  };
  wasmArgs = {
    src = wasmSrc;
    pname = "hipuppy-wasm";
    version = "0.1.0";
    strictDeps = true;
    CARGO_BUILD_TARGET = "wasm32-unknown-unknown";
    cargoExtraArgs = "-p hipuppy-wasm";
    doCheck = false;
  };
  core = craneLib.buildPackage (wasmArgs // {
    cargoArtifacts = craneLib.buildDepsOnly wasmArgs;
    nativeBuildInputs = [ wasm-bindgen-cli binaryen ];
    installPhaseCommand = ''
      mkdir -p $out
      wasm-bindgen --target web --out-dir $out target/wasm32-unknown-unknown/release/hipuppy_wasm.wasm
      wasm-opt -Oz --enable-bulk-memory --enable-nontrapping-float-to-int -o $out/hipuppy_wasm_bg.wasm $out/hipuppy_wasm_bg.wasm
    '';
  });
  src = lib.fileset.toSource {
    root = ../.;
    fileset = lib.fileset.unions [ ../web ../themes ];
  };
in
stdenv.mkDerivation (finalAttrs: {
  pname = "hipuppy-web";
  version = "0.1.0";
  inherit src;
  sourceRoot = "source/web";

  pnpmDeps = fetchPnpmDeps {
    inherit (finalAttrs) pname version src sourceRoot;
    pnpm = pnpm_12;
    fetcherVersion = 5;
    hash = "sha256-qv6l1qgRh/FjvTAZvvJAoIiDlhi082LlX6KuyRIJ+3E=";
  };

  nativeBuildInputs = [ nodejs_22 pnpm_12 pnpmConfigHook ];

  # Release builds talk to the production API unless overridden.
  VITE_API_BASE = "https://api.hipuppy.app";

  buildPhase = ''
    runHook preBuild
    mkdir -p src/lib/core/generated
    cp ${core}/* src/lib/core/generated/
    pnpm run build
    runHook postBuild
  '';

  installPhase = ''
    runHook preInstall
    cp -r build $out
    runHook postInstall
  '';

  passthru.core = core;
})
