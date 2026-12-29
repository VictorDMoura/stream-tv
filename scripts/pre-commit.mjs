import { execFileSync, spawnSync } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const isWindows = process.platform === 'win32';

function getStagedFiles() {
  const output = execFileSync(
    'git',
    ['diff', '--cached', '--name-only', '--diff-filter=ACMR'],
    { cwd: rootDir, encoding: 'utf8' },
  );
  return output
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean);
}

function runStep(label, command, args) {
  console.log(`\n[pre-commit] ${label}`);
  const result = isWindows
    ? spawnSync('cmd.exe', ['/c', command, ...args], { cwd: rootDir, stdio: 'inherit' })
    : spawnSync(command, args, { cwd: rootDir, stdio: 'inherit' });

  if (result.error) {
    console.error(`[pre-commit] Error running "${label}":`, result.error.message);
    process.exit(1);
  }
  if (result.status !== 0) {
    process.exit(result.status ?? 1);
  }
}

const stagedFiles = getStagedFiles();
const hasBackendChanges = stagedFiles.some((file) => file.startsWith('backend/'));
const hasFrontendChanges = stagedFiles.some((file) => file.startsWith('frontend/'));
const hasRokuChanges = stagedFiles.some((file) => file.startsWith('roku/'));

if (!hasBackendChanges && !hasFrontendChanges && !hasRokuChanges) {
  console.log('[pre-commit] No backend/, frontend/, or roku/ files staged. Skipping module linters.');
  process.exit(0);
}

if (hasBackendChanges) {
  runStep('Backend: Checkstyle (Maven)', 'node', ['scripts/run-backend-checkstyle.mjs']);
}

if (hasFrontendChanges) {
  runStep('Frontend: ESLint (Angular)', 'npm', ['--prefix', 'frontend', 'run', 'lint']);
  runStep('Frontend: Prettier check', 'npm', ['--prefix', 'frontend', 'run', 'format:check']);
}

if (hasRokuChanges) {
  runStep('Roku: Tooling tests (node:test)', 'npm', ['run', 'roku:test']);
}

console.log('\n[pre-commit] All checks passed!');
