import { spawnSync } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const backendDir = path.join(rootDir, 'backend');
const isWindows = process.platform === 'win32';

const result = isWindows
  ? spawnSync('cmd.exe', ['/c', 'mvnw.cmd', '--batch-mode', 'checkstyle:check'], {
      cwd: backendDir,
      stdio: 'inherit',
    })
  : spawnSync('./mvnw', ['--batch-mode', 'checkstyle:check'], {
      cwd: backendDir,
      stdio: 'inherit',
    });

if (result.error) {
  console.error('Failed to run Maven Checkstyle:', result.error.message);
  process.exit(1);
}

process.exit(result.status ?? 1);
