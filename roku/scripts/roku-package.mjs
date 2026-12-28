import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  buildRokuPackageEntries,
  createZipBuffer,
  loadRokuEnv,
  normalizeServerUrl,
} from './lib/roku-tools.mjs';

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const rokuDir = path.resolve(scriptDir, '..');
const envPath = path.join(rokuDir, '.env');
const distDir = path.join(rokuDir, 'dist');
const outputZip = path.join(distDir, 'stream-tv-roku.zip');

const env = loadRokuEnv(envPath);
const rawServerUrl = env.STREAMTV_SERVER_URL;
const serverUrl = rawServerUrl ? normalizeServerUrl(rawServerUrl) : '';

if (rawServerUrl && !serverUrl) {
  console.error(
    `[roku:package] STREAMTV_SERVER_URL invalida: "${rawServerUrl}". Use o formato http://IP:8080.`,
  );
  process.exit(1);
}

const entries = buildRokuPackageEntries(rokuDir, serverUrl);
const zipBuffer = createZipBuffer(entries);

fs.mkdirSync(distDir, { recursive: true });
fs.writeFileSync(outputZip, zipBuffer);

console.log(`[roku:package] Pacote gerado: ${outputZip}`);
console.log(`[roku:package] Arquivos: ${entries.length} | Tamanho: ${zipBuffer.length} bytes`);
console.log(
  `[roku:package] URL padrao do backend: ${serverUrl ? `${serverUrl} (embutida)` : 'nao definida (configuravel na TV)'}`,
);
