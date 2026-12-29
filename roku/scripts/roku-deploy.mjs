import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  buildRokuPackageEntries,
  createZipBuffer,
  deployZipToRoku,
  loadRokuEnv,
  normalizeServerUrl,
  validateRokuHost,
} from './lib/roku-tools.mjs';

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const rokuDir = path.resolve(scriptDir, '..');
const envPath = path.join(rokuDir, '.env');
const distDir = path.join(rokuDir, 'dist');
const outputZip = path.join(distDir, 'stream-tv-roku.zip');

const noLaunch = process.argv.includes('--no-launch');
const env = loadRokuEnv(envPath);

const host = validateRokuHost(env.ROKU_HOST);
const user = env.ROKU_USER || 'rokudev';
const pass = env.ROKU_PASS;
const rawServerUrl = env.STREAMTV_SERVER_URL;
const serverUrl = rawServerUrl ? normalizeServerUrl(rawServerUrl) : '';

const missing = [];
if (!host) missing.push('ROKU_HOST');
if (!user) missing.push('ROKU_USER');
if (!pass) missing.push('ROKU_PASS');

if (missing.length > 0) {
  console.error(
    `[roku:deploy] Configuracao ausente ou invalida (${missing.join(', ')}). Execute "npm run roku:setup" para configurar roku/.env.`,
  );
  process.exit(1);
}

if (rawServerUrl && !serverUrl) {
  console.error(
    `[roku:deploy] STREAMTV_SERVER_URL invalida: "${rawServerUrl}". Use o formato http://IP:8080.`,
  );
  process.exit(1);
}

const entries = buildRokuPackageEntries(rokuDir, serverUrl);
const zipBuffer = createZipBuffer(entries);

fs.mkdirSync(distDir, { recursive: true });
fs.writeFileSync(outputZip, zipBuffer);

console.log(`[roku:deploy] Pacote gerado (${entries.length} arquivos, ${zipBuffer.length} bytes).`);
console.log(`[roku:deploy] Enviando para Roku em ${host}...`);

try {
  const result = await deployZipToRoku({
    host,
    user,
    pass,
    zipBuffer,
    launch: !noLaunch,
  });

  console.log(`[roku:deploy] ${result.message}`);
  if (result.launched) {
    console.log('[roku:deploy] StreamTV aberto na Roku TV.');
  } else if (result.launchWarning) {
    console.warn(`[roku:deploy] Aviso: ${result.launchWarning}`);
  }
} catch (err) {
  console.error(`[roku:deploy] Erro: ${err.message}`);
  process.exit(1);
}
