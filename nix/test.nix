# VM test: deploy the module on a 2 GB / 4 vCPU machine, check it serves,
# survives a burst of load, and stays inside the memory budget.
{ self, pkgs }:
pkgs.testers.runNixOSTest {
  name = "hipuppy";
  nodes.server = { pkgs, ... }: {
    imports = [ self.nixosModules.default ];
    virtualisation = { memorySize = 2048; cores = 4; diskSize = 4096; };
    services.hipuppy = {
      enable = true;
      domain = "localhost";
      webOrigin = "http://localhost:5173";
      caddy = false;
      powDifficulty = 8;
    };
    environment.systemPackages = [ pkgs.curl pkgs.oha pkgs.jq ];
  };
  testScript = ''
    server.wait_for_unit("hipuppy.service")
    server.wait_until_succeeds("curl -sf http://127.0.0.1:8787/healthz")

    # Secrets were generated once and are private.
    server.succeed("test \"$(stat -c %a /var/lib/hipuppy-secrets/master_key)\" = 600")

    # Proof-of-work challenges are issued.
    out = server.succeed("curl -sf -XPOST -H 'content-type: application/json' -d '{}' http://127.0.0.1:8787/v1/auth/pow | jq -r .difficulty")
    assert out.strip() == "8", out

    # Unauthenticated calls are refused, and responses carry security headers.
    server.succeed("test \"$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8787/v1/me)\" = 401")
    server.succeed("curl -sI http://127.0.0.1:8787/healthz | grep -i '^x-content-type-options: nosniff'")

    # A burst of load, then check memory.
    server.succeed("oha -z 15s -c 64 --no-tui http://127.0.0.1:8787/healthz > /tmp/oha.txt")
    server.succeed("oha -z 10s -c 32 --no-tui -m POST -H 'content-type: application/json' -d '{}' http://127.0.0.1:8787/v1/auth/pow >> /tmp/oha.txt")
    print(server.succeed("grep -E 'Success rate|Requests/sec' /tmp/oha.txt"))
    api = int(server.succeed("systemctl show -P MemoryCurrent hipuppy.service").strip())
    pg = int(server.succeed("systemctl show -P MemoryCurrent postgresql.service").strip())
    print(f"api memory: {api // 2**20} MiB, postgres memory: {pg // 2**20} MiB")
    assert api < 200 * 2**20, f"API uses {api // 2**20} MiB"
    assert api + pg < 1024 * 2**20, f"API + Postgres use {(api + pg) // 2**20} MiB"
    server.succeed("systemctl is-active hipuppy.service")

    # Restarting keeps the same secrets and data.
    before = server.succeed("sha256sum /var/lib/hipuppy-secrets/master_key")
    server.systemctl("restart hipuppy.service")
    server.wait_until_succeeds("curl -sf http://127.0.0.1:8787/healthz")
    assert before == server.succeed("sha256sum /var/lib/hipuppy-secrets/master_key")
  '';
}
