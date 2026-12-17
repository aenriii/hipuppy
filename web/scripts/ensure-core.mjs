import { existsSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = dirname(fileURLToPath(import.meta.url));
const webDir = resolve(__dirname, '..');
const generatedWasm = resolve(webDir, 'src/lib/core/generated/hipuppy_wasm_bg.wasm');

if (existsSync(generatedWasm)) {
  process.exit(0);
}

const buildScript = resolve(webDir, '../scripts/build-web-core.sh');
console.log('[hipuppy-web] wasm core missing; running scripts/build-web-core.sh ...');
const res = spawnSync(buildScript, { stdio: 'inherit', cwd: resolve(webDir, '..') });
if (res.status !== 0) {
  process.exit(res.status ?? 1);
}
