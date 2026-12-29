import fs from 'node:fs';
import path from 'node:path';
import readline from 'node:readline/promises';
import { fileURLToPath } from 'node:url';
import {
  buildRokuPackageEntries,
  createZipBuffer,
  deployZipToRoku,
  detectLanIpv4Addresses,
  formatEnvFile,
  loadRokuEnv,
  normalizeServerUrl,
  validateRokuHost,
} from './lib/roku-tools.mjs';

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const rokuDir = path.resolve(scriptDir, '..');
const envPath = path.join(rokuDir, '.env');
const distDir = path.join(rokuDir, 'dist');
const outputZip = path.join(distDir, 'stream-tv-roku.zip');

function promptHidden(question) {
  return new Promise((resolve, reject) => {
    const stdin = process.stdin;
    const stdout = process.stdout;
    stdout.write(question);

    let input = '';
    const wasRaw = Boolean(stdin.isRaw);

    const cleanup = () => {
      stdin.removeListener('data', onData);
      if (stdin.isTTY && typeof stdin.setRawMode === 'function') {
        stdin.setRawMode(wasRaw);
      }
      stdin.pause();
    };

    const onData = (chunk) => {
      const text = chunk.toString('utf8');
      for (const ch of text) {
        if (ch === '\r' || ch === '\n') {
          cleanup();
          stdout.write('\n');
          resolve(input);
          return;
        }
        if (ch === '\u0003') {
          cleanup();
          stdout.write('\n');
          reject(new Error('Operacao cancelada pelo usuario.'));
          return;
        }
        if (ch === '\u007f' || ch === '\b') {
          if (input.length > 0) {
            input = input.slice(0, -1);
          }
          continue;
        }
        input += ch;
      }
    };

    if (stdin.isTTY && typeof stdin.setRawMode === 'function') {
      stdin.setRawMode(true);
    }
    stdin.resume();
    stdin.on('data', onData);
  });
}

async function run() {
  const existing = loadRokuEnv(envPath);
  const lanIps = detectLanIpv4Addresses();
  const suggestedServer = existing.STREAMTV_SERVER_URL || (lanIps[0] ? `http://${lanIps[0]}:8080` : '');

  console.log('=== Configuracao do Cliente Roku StreamTV ===');
  console.log('Se ainda nao ativou o Modo Desenvolvedor na Roku TV:');
  console.log('  Pressione: Home x3, Cima x2, Direita, Esquerda, Direita, Esquerda, Direita');
  console.log('  Defina uma senha para o usuario "rokudev" e anote o IP exibido na TV.\n');

  const rl = readline.createInterface({
    input: process.stdin,
    output: process.stdout,
  });

  try {
    let host = '';
    while (!host) {
      const label = existing.ROKU_HOST ? ` [${existing.ROKU_HOST}]` : '';
      const rawHost = (await rl.question(`IP ou hostname da Roku TV${label}: `)).trim();
      const candidate = rawHost || existing.ROKU_HOST;
      host = validateRokuHost(candidate);
      if (!host) {
        console.log('  Informe um IP ou hostname valido (ex.: 192.168.1.50, sem http://).');
      }
    }

    const defaultUser = existing.ROKU_USER || 'rokudev';
    const rawUser = (await rl.question(`Usuario dev da Roku [${defaultUser}]: `)).trim();
    const user = rawUser || defaultUser;

    let serverUrl = '';
    while (true) {
      const label = suggestedServer ? ` [${suggestedServer}]` : '';
      const rawServer = (
        await rl.question(`URL padrao do backend StreamTV (opcional, ENTER pula)${label}: `)
      ).trim();
      const candidate = rawServer || suggestedServer;
      if (!candidate) {
        serverUrl = '';
        break;
      }
      const normalized = normalizeServerUrl(candidate);
      if (normalized) {
        serverUrl = normalized;
        break;
      }
      console.log('  URL invalida. Use o formato http://IP:8080.');
    }

    rl.close();

    let pass = '';
    const hasExistingPass = Boolean(existing.ROKU_PASS);
    const passPrompt = hasExistingPass
      ? 'Senha dev da Roku (ENTER mantem a atual): '
      : 'Senha dev da Roku: ';

    if (process.stdin.isTTY) {
      pass = await promptHidden(passPrompt);
    } else {
      const fallbackRl = readline.createInterface({
        input: process.stdin,
        output: process.stdout,
      });
      pass = await fallbackRl.question(passPrompt);
      fallbackRl.close();
    }

    if (!pass && hasExistingPass) {
      pass = existing.ROKU_PASS;
    }

    if (!pass) {
      throw new Error('Senha dev da Roku nao pode ficar em branco.');
    }

    const envContent = formatEnvFile({ host, user, pass, serverUrl });
    fs.writeFileSync(envPath, envContent, { encoding: 'utf8', mode: 0o600 });
    console.log(`\n[roku:setup] Configuracao salva em ${envPath} (ignorado pelo Git).`);

    const deployRl = readline.createInterface({
      input: process.stdin,
      output: process.stdout,
    });
    const answer = (
      await deployRl.question('Empacotar e instalar na Roku TV agora? (S/n): ')
    )
      .trim()
      .toLowerCase();
    deployRl.close();

    if (answer === 'n' || answer === 'nao' || answer === 'no') {
      console.log('[roku:setup] Pronto! Quando quiser instalar, execute: npm run roku:deploy');
      return;
    }

    const entries = buildRokuPackageEntries(rokuDir, serverUrl);
    const zipBuffer = createZipBuffer(entries);
    fs.mkdirSync(distDir, { recursive: true });
    fs.writeFileSync(outputZip, zipBuffer);

    console.log(`[roku:setup] Pacote gerado (${entries.length} arquivos, ${zipBuffer.length} bytes).`);
    console.log(`[roku:setup] Enviando para Roku em ${host}...`);

    const result = await deployZipToRoku({
      host,
      user,
      pass,
      zipBuffer,
      launch: true,
    });

    console.log(`[roku:setup] ${result.message}`);
    if (result.launched) {
      console.log('[roku:setup] StreamTV aberto na Roku TV.');
    } else if (result.launchWarning) {
      console.warn(`[roku:setup] Aviso: ${result.launchWarning}`);
    }
  } finally {
    rl.close();
  }
}

run().catch((err) => {
  console.error(`[roku:setup] Erro: ${err.message}`);
  process.exit(1);
});
