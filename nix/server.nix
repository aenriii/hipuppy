{ lib, craneLib, pkg-config, openssl }:
let
  root = ../.;
  src = lib.fileset.toSource {
    inherit root;
    fileset = lib.fileset.unions [
      ../Cargo.toml
      ../Cargo.lock
      ../.cargo
      ../crates
      ../i18n
      ../themes
    ];
  };
  common = {
    inherit src;
    pname = "hipuppy-server";
    version = "0.1.0";
    strictDeps = true;
    nativeBuildInputs = [ pkg-config ];
    buildInputs = [ openssl ];
    # sqlx uses checked-in query metadata, never a live database, at build time.
    SQLX_OFFLINE = "true";
    cargoExtraArgs = "-p hipuppy-server";
  };
  cargoArtifacts = craneLib.buildDepsOnly common;
in
craneLib.buildPackage (common // {
  inherit cargoArtifacts;
  doCheck = false;
  meta.mainProgram = "hipuppy-server";
})
