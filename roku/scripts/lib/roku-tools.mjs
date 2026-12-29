import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import https from 'node:https';
import os from 'node:os';
import path from 'node:path';
import zlib from 'node:zlib';

const ENV_KEYS = ['ROKU_HOST', 'ROKU_USER', 'ROKU_PASS', 'STREAMTV_SERVER_URL'];
const DEFAULT_DOS_TIME = 0x0000;
const DEFAULT_DOS_DATE = 0x5c21; // 2026-01-01

const CRC32_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let i = 0; i < 256; i += 1) {
    let c = i;
    for (let j = 0; j < 8; j += 1) {
      c = (c & 1) !== 0 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    }
    table[i] = c >>> 0;
  }
  return table;
})();

function crc32(buffer) {
  let crc = 0xffffffff;
  for (let i = 0; i < buffer.length; i += 1) {
    crc = CRC32_TABLE[(crc ^ buffer[i]) & 0xff] ^ (crc >>> 8);
  }
  return (crc ^ 0xffffffff) >>> 0;
}

export function parseEnvContent(content) {
  const result = {};
  if (typeof content !== 'string') {
    return result;
  }

  for (const rawLine of content.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith('#')) {
      continue;
    }

    const eqIndex = line.indexOf('=');
    if (eqIndex <= 0) {
      continue;
    }

    const key = line.slice(0, eqIndex).trim();
    let value = line.slice(eqIndex + 1).trim();

    if (
      value.length >= 2 &&
      ((value.startsWith('"') && value.endsWith('"')) ||
        (value.startsWith("'") && value.endsWith("'")))
    ) {
      value = value.slice(1, -1);
    }

    result[key] = value;
  }

  return result;
}

function assertSingleLine(name, value) {
  if (/[\r\n]/.test(value)) {
    throw new Error(`Valor invalido para ${name}: quebras de linha nao sao permitidas.`);
  }
}

export function formatEnvFile({ host = '', user = 'rokudev', pass = '', serverUrl = '' }) {
  const cleanHost = String(host).trim();
  const cleanUser = String(user).trim() || 'rokudev';
  const cleanPass = String(pass);
  const cleanServerUrl = serverUrl ? normalizeServerUrl(serverUrl) : '';

  assertSingleLine('ROKU_HOST', cleanHost);
  assertSingleLine('ROKU_USER', cleanUser);
  assertSingleLine('ROKU_PASS', cleanPass);
  assertSingleLine('STREAMTV_SERVER_URL', cleanServerUrl);

  const quoteIfNeeded = (val) => {
    if (!val) return '';
    if (/[\s#"']/.test(val)) {
      return `"${val.replaceAll('"', '')}"`;
    }
    return val;
  };

  return [
    '# Configuracao local do cliente Roku (nao commitar)',
    `ROKU_HOST=${cleanHost}`,
    `ROKU_USER=${cleanUser}`,
    `ROKU_PASS=${quoteIfNeeded(cleanPass)}`,
    `STREAMTV_SERVER_URL=${cleanServerUrl}`,
    '',
  ].join('\n');
}

export function loadRokuEnv(envPath, processEnv = process.env) {
  const fileValues = fs.existsSync(envPath)
    ? parseEnvContent(fs.readFileSync(envPath, 'utf8'))
    : {};

  const resolved = {};
  for (const key of ENV_KEYS) {
    const envVal = processEnv[key];
    if (typeof envVal === 'string' && envVal.length > 0) {
      resolved[key] = envVal;
    } else if (typeof fileValues[key] === 'string') {
      resolved[key] = fileValues[key];
    } else {
      resolved[key] = '';
    }
  }

  if (!resolved.ROKU_USER) {
    resolved.ROKU_USER = 'rokudev';
  }

  return resolved;
}

function isValidPort(portStr) {
  if (!/^\d{1,5}$/.test(portStr)) {
    return false;
  }
  const port = Number(portStr);
  return Number.isInteger(port) && port >= 1 && port <= 65535;
}

function isValidHostname(hostname) {
  if (!hostname || hostname.length > 253) {
    return false;
  }

  return hostname.split('.').every(
    (label) =>
      label.length > 0 &&
      label.length <= 63 &&
      /^[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?$/.test(label),
  );
}

export function normalizeServerUrl(raw) {
  if (typeof raw !== 'string') {
    return '';
  }

  const trimmed = raw.trim();
  if (!trimmed) {
    return '';
  }

  if (/[\s\x00-\x1f\x7f"'\\@?#]/.test(trimmed)) {
    return '';
  }

  const schemeMatch = /^([a-zA-Z][a-zA-Z0-9+.-]*):\/\//.exec(trimmed);
  if (schemeMatch && !/^https?$/i.test(schemeMatch[1])) {
    return '';
  }

  const withScheme = schemeMatch ? trimmed : `http://${trimmed}`;
  const withoutScheme = withScheme.replace(/^https?:\/\//i, '');
  const authority = withoutScheme.endsWith('/') ? withoutScheme.slice(0, -1) : withoutScheme;

  if (!authority || authority.includes('/') || authority.endsWith(':')) {
    return '';
  }

  if (authority.startsWith('[')) {
    const closeIdx = authority.indexOf(']');
    if (closeIdx <= 1) {
      return '';
    }
    const ipv6 = authority.slice(1, closeIdx);
    if (!/^[0-9a-fA-F:]+$/.test(ipv6)) {
      return '';
    }
    const rest = authority.slice(closeIdx + 1);
    if (rest && (!rest.startsWith(':') || !isValidPort(rest.slice(1)))) {
      return '';
    }
  } else {
    const colonIdx = authority.indexOf(':');
    const hostPart = colonIdx >= 0 ? authority.slice(0, colonIdx) : authority;
    if (colonIdx >= 0) {
      const portPart = authority.slice(colonIdx + 1);
      if (portPart.includes(':') || !isValidPort(portPart)) {
        return '';
      }
    }
    if (!isValidHostname(hostPart)) {
      return '';
    }
  }

  let parsed;
  try {
    parsed = new URL(withScheme);
  } catch {
    return '';
  }

  if (
    (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') ||
    !parsed.hostname ||
    parsed.username ||
    parsed.password ||
    parsed.pathname !== '/' ||
    parsed.search ||
    parsed.hash
  ) {
    return '';
  }

  if (parsed.port && !isValidPort(parsed.port)) {
    return '';
  }

  return parsed.origin;
}

export function validateRokuHost(raw) {
  if (typeof raw !== 'string') {
    return '';
  }

  const trimmed = raw.trim();
  if (!trimmed) {
    return '';
  }

  if (/[\s\x00-\x1f\x7f/\\?#]|^https?:/i.test(trimmed)) {
    return '';
  }

  const isBracketedIpv6 = /^\[[0-9a-fA-F:]+\]$/.test(trimmed);
  const isHostOrIpv4 = /^[a-zA-Z0-9.-]+$/.test(trimmed) && !trimmed.startsWith('.') && !trimmed.endsWith('.');

  if (!isBracketedIpv6 && !isHostOrIpv4) {
    return '';
  }

  return trimmed;
}

function getPrivateIpv4Priority(address) {
  if (address.startsWith('192.168.')) return 0;
  if (address.startsWith('10.')) return 1;
  const match172 = /^172\.(\d{1,3})\./.exec(address);
  if (match172) {
    const secondOctet = Number(match172[1]);
    if (secondOctet >= 16 && secondOctet <= 31) {
      return 2;
    }
  }
  return 3;
}

export function detectLanIpv4Addresses(networkInterfaces = os.networkInterfaces()) {
  const candidates = new Set();

  for (const entries of Object.values(networkInterfaces ?? {})) {
    if (!Array.isArray(entries)) {
      continue;
    }
    for (const entry of entries) {
      const isIpv4 = entry.family === 'IPv4' || entry.family === 4;
      if (isIpv4 && !entry.internal && typeof entry.address === 'string' && entry.address) {
        candidates.add(entry.address);
      }
    }
  }

  return [...candidates].sort((a, b) => {
    const diff = getPrivateIpv4Priority(a) - getPrivateIpv4Priority(b);
    return diff !== 0 ? diff : a.localeCompare(b);
  });
}

export function injectServerUrlIntoConfigBrs(sourceText, defaultServerUrl = '') {
  if (typeof sourceText !== 'string') {
    throw new Error('Conteudo invalido para source/config.brs.');
  }

  let normalized = '';
  if (defaultServerUrl) {
    normalized = normalizeServerUrl(defaultServerUrl);
    if (!normalized) {
      throw new Error(
        `STREAMTV_SERVER_URL invalida: "${defaultServerUrl}". Use o formato http://IP:8080.`,
      );
    }
  }

  const pattern = /(function\s+getDefaultServerUrl\s*\(\s*\)\s+as\s+String\r?\n\s*return\s+)"[^"]*"/i;
  if (!pattern.test(sourceText)) {
    throw new Error('Nao foi possivel localizar getDefaultServerUrl() em source/config.brs.');
  }

  return sourceText.replace(pattern, `$1"${normalized}"`);
}

function normalizeZipEntryName(rawName) {
  if (typeof rawName !== 'string') {
    throw new Error('Nome de entrada ZIP invalido.');
  }

  const posix = rawName.replaceAll('\\', '/').replace(/^\/+/, '');
  if (!posix || posix.endsWith('/')) {
    throw new Error(`Nome de entrada ZIP invalido: "${rawName}".`);
  }

  if (posix.includes(':') || posix.split('/').some((part) => part === '..' || part === '.' || part === '')) {
    throw new Error(`Caminho nao permitido no pacote ZIP: "${rawName}".`);
  }

  return posix;
}

export function createZipBuffer(entries) {
  if (!Array.isArray(entries) || entries.length === 0) {
    throw new Error('Nenhuma entrada fornecida para criar o pacote ZIP.');
  }

  const localParts = [];
  const centralParts = [];
  let offset = 0;

  for (const entry of entries) {
    const name = normalizeZipEntryName(entry.name);
    const nameBuf = Buffer.from(name, 'utf8');
    const dataBuf = Buffer.isBuffer(entry.data) ? entry.data : Buffer.from(entry.data);
    const compressedBuf = zlib.deflateRawSync(dataBuf);
    const checksum = crc32(dataBuf);

    const localHeader = Buffer.alloc(30);
    localHeader.writeUInt32LE(0x04034b50, 0);
    localHeader.writeUInt16LE(20, 4); // version needed
    localHeader.writeUInt16LE(0x0800, 6); // UTF-8 flag
    localHeader.writeUInt16LE(8, 8); // deflate
    localHeader.writeUInt16LE(DEFAULT_DOS_TIME, 10);
    localHeader.writeUInt16LE(DEFAULT_DOS_DATE, 12);
    localHeader.writeUInt32LE(checksum, 14);
    localHeader.writeUInt32LE(compressedBuf.length, 18);
    localHeader.writeUInt32LE(dataBuf.length, 22);
    localHeader.writeUInt16LE(nameBuf.length, 26);
    localHeader.writeUInt16LE(0, 28); // extra length

    localParts.push(localHeader, nameBuf, compressedBuf);

    const centralHeader = Buffer.alloc(46);
    centralHeader.writeUInt32LE(0x02014b50, 0);
    centralHeader.writeUInt16LE(20, 4); // version made by
    centralHeader.writeUInt16LE(20, 6); // version needed
    centralHeader.writeUInt16LE(0x0800, 8); // UTF-8 flag
    centralHeader.writeUInt16LE(8, 10); // deflate
    centralHeader.writeUInt16LE(DEFAULT_DOS_TIME, 12);
    centralHeader.writeUInt16LE(DEFAULT_DOS_DATE, 14);
    centralHeader.writeUInt32LE(checksum, 16);
    centralHeader.writeUInt32LE(compressedBuf.length, 20);
    centralHeader.writeUInt32LE(dataBuf.length, 24);
    centralHeader.writeUInt16LE(nameBuf.length, 28);
    centralHeader.writeUInt16LE(0, 30); // extra length
    centralHeader.writeUInt16LE(0, 32); // comment length
    centralHeader.writeUInt16LE(0, 34); // disk number start
    centralHeader.writeUInt16LE(0, 36); // internal attrs
    centralHeader.writeUInt32LE(0, 38); // external attrs
    centralHeader.writeUInt32LE(offset, 42);

    centralParts.push(centralHeader, nameBuf);

    offset += localHeader.length + nameBuf.length + compressedBuf.length;
  }

  const centralSize = centralParts.reduce((sum, part) => sum + part.length, 0);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(0, 4); // disk number
  eocd.writeUInt16LE(0, 6); // central dir disk
  eocd.writeUInt16LE(entries.length, 8);
  eocd.writeUInt16LE(entries.length, 10);
  eocd.writeUInt32LE(centralSize, 12);
  eocd.writeUInt32LE(offset, 16);
  eocd.writeUInt16LE(0, 20); // comment length

  return Buffer.concat([...localParts, ...centralParts, eocd]);
}

function collectFilesRecursively(baseDir, currentDir, output) {
  if (!fs.existsSync(currentDir)) {
    return;
  }

  const dirEntries = fs.readdirSync(currentDir, { withFileTypes: true });
  for (const dirEntry of dirEntries) {
    const fullPath = path.join(currentDir, dirEntry.name);
    if (dirEntry.isDirectory()) {
      collectFilesRecursively(baseDir, fullPath, output);
    } else if (dirEntry.isFile()) {
      const relPosix = path.relative(baseDir, fullPath).split(path.sep).join('/');
      output.push({ name: relPosix, fullPath });
    }
  }
}

export function buildRokuPackageEntries(rokuDir, defaultServerUrl = '') {
  const manifestPath = path.join(rokuDir, 'manifest');
  if (!fs.existsSync(manifestPath)) {
    throw new Error(`Arquivo manifest nao encontrado em "${rokuDir}".`);
  }

  const files = [{ name: 'manifest', fullPath: manifestPath }];
  collectFilesRecursively(rokuDir, path.join(rokuDir, 'source'), files);
  collectFilesRecursively(rokuDir, path.join(rokuDir, 'components'), files);

  files.sort((a, b) => a.name.localeCompare(b.name));

  return files.map((file) => {
    if (file.name === 'source/config.brs' && defaultServerUrl) {
      const sourceText = fs.readFileSync(file.fullPath, 'utf8');
      const injected = injectServerUrlIntoConfigBrs(sourceText, defaultServerUrl);
      return { name: file.name, data: Buffer.from(injected, 'utf8') };
    }

    return { name: file.name, data: fs.readFileSync(file.fullPath) };
  });
}

export function parseDigestChallenge(wwwAuthenticateHeader) {
  if (typeof wwwAuthenticateHeader !== 'string') {
    throw new Error('Cabecalho WWW-Authenticate ausente.');
  }

  const digestMatch = /(?:^|,)\s*Digest\s+(.+)$/i.exec(wwwAuthenticateHeader.trim());
  if (!digestMatch) {
    throw new Error('Servidor nao retornou desafio HTTP Digest valido.');
  }

  const params = {};
  const pairRegex = /([a-zA-Z0-9_-]+)\s*=\s*(?:"((?:\\.|[^"\\])*)"|([^\s,]+))/g;
  let match;
  while ((match = pairRegex.exec(digestMatch[1])) !== null) {
    const key = match[1].toLowerCase();
    const rawValue = match[2] !== undefined ? match[2].replace(/\\(.)/g, '$1') : match[3];
    params[key] = rawValue;
  }

  if (!params.realm || !params.nonce) {
    throw new Error('Desafio HTTP Digest incompleto (realm/nonce ausente).');
  }

  return params;
}

function digestHash(algorithm, input) {
  return crypto.createHash(algorithm).update(input, 'utf8').digest('hex');
}

export function buildDigestAuthHeader({
  method,
  uri,
  username,
  password,
  challenge,
  nc = '00000001',
  cnonce = crypto.randomBytes(8).toString('hex'),
}) {
  const rawAlg = (challenge.algorithm || 'MD5').toUpperCase();
  let hashAlg = 'md5';
  let isSess = false;

  if (rawAlg === 'SHA-256' || rawAlg === 'SHA-256-SESS') {
    hashAlg = 'sha256';
    isSess = rawAlg.endsWith('-SESS');
  } else if (rawAlg === 'MD5' || rawAlg === 'MD5-SESS') {
    hashAlg = 'md5';
    isSess = rawAlg.endsWith('-SESS');
  } else {
    throw new Error(`Algoritmo Digest nao suportado: ${rawAlg}`);
  }

  let ha1 = digestHash(hashAlg, `${username}:${challenge.realm}:${password}`);
  if (isSess) {
    ha1 = digestHash(hashAlg, `${ha1}:${challenge.nonce}:${cnonce}`);
  }

  const ha2 = digestHash(hashAlg, `${method.toUpperCase()}:${uri}`);

  let qop;
  if (challenge.qop) {
    const qopOptions = challenge.qop
      .split(',')
      .map((item) => item.trim().toLowerCase())
      .filter(Boolean);
    if (qopOptions.includes('auth')) {
      qop = 'auth';
    } else if (qopOptions.length > 0) {
      throw new Error(`Modo qop nao suportado no desafio Digest: ${challenge.qop}`);
    }
  }

  const response = qop
    ? digestHash(hashAlg, `${ha1}:${challenge.nonce}:${nc}:${cnonce}:${qop}:${ha2}`)
    : digestHash(hashAlg, `${ha1}:${challenge.nonce}:${ha2}`);

  const parts = [
    `username="${username.replaceAll('"', '')}"`,
    `realm="${challenge.realm}"`,
    `nonce="${challenge.nonce}"`,
    `uri="${uri}"`,
    `response="${response}"`,
  ];

  if (challenge.algorithm) {
    parts.push(`algorithm=${challenge.algorithm}`);
  }
  if (qop) {
    parts.push(`qop=${qop}`, `nc=${nc}`, `cnonce="${cnonce}"`);
  }
  if (challenge.opaque) {
    parts.push(`opaque="${challenge.opaque}"`);
  }

  return `Digest ${parts.join(', ')}`;
}

export function buildMultipartFormData(fields, fileField) {
  const boundary = `----StreamTVRoku${crypto.randomBytes(12).toString('hex')}`;
  const chunks = [];

  for (const [name, value] of Object.entries(fields ?? {})) {
    const safeName = String(name).replace(/[\r\n"]/g, '');
    chunks.push(
      Buffer.from(
        `--${boundary}\r\nContent-Disposition: form-data; name="${safeName}"\r\n\r\n${String(value)}\r\n`,
        'utf8',
      ),
    );
  }

  if (fileField) {
    const safeName = String(fileField.name).replace(/[\r\n"]/g, '');
    const safeFilename = String(fileField.filename).replace(/[\r\n"]/g, '');
    const safeType = String(fileField.contentType || 'application/octet-stream').replace(/[\r\n]/g, '');
    const dataBuf = Buffer.isBuffer(fileField.data) ? fileField.data : Buffer.from(fileField.data);

    chunks.push(
      Buffer.from(
        `--${boundary}\r\nContent-Disposition: form-data; name="${safeName}"; filename="${safeFilename}"\r\nContent-Type: ${safeType}\r\n\r\n`,
        'utf8',
      ),
      dataBuf,
      Buffer.from('\r\n', 'utf8'),
    );
  }

  chunks.push(Buffer.from(`--${boundary}--\r\n`, 'utf8'));

  return {
    contentType: `multipart/form-data; boundary=${boundary}`,
    body: Buffer.concat(chunks),
  };
}

function sendHttpRequest({ hostname, port, method, path: reqPath, headers, body, timeoutMs }) {
  return new Promise((resolve, reject) => {
    const req = http.request(
      {
        hostname,
        port,
        method,
        path: reqPath,
        headers,
      },
      (res) => {
        const chunks = [];
        res.on('data', (chunk) => chunks.push(chunk));
        res.on('end', () => {
          resolve({
            statusCode: res.statusCode ?? 0,
            headers: res.headers,
            body: Buffer.concat(chunks).toString('utf8'),
          });
        });
      },
    );

    req.setTimeout(timeoutMs, () => {
      req.destroy(new Error(`Tempo esgotado apos ${timeoutMs}ms conectando em ${hostname}:${port}.`));
    });

    req.on('error', reject);

    if (body) {
      req.write(body);
    }
    req.end();
  });
}

function redactSecret(message, secret) {
  if (!secret || typeof message !== 'string') {
    return message;
  }
  return message.split(secret).join('***');
}

function extractPlainTextError(html, secret) {
  const plain = String(html || '')
    .replace(/<script[\s\S]*?<\/script>/gi, ' ')
    .replace(/<style[\s\S]*?<\/style>/gi, ' ')
    .replace(/<[^>]+>/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  const truncated = plain.length > 240 ? `${plain.slice(0, 240)}...` : plain;
  return redactSecret(truncated, secret);
}

export async function deployZipToRoku({
  host,
  user = 'rokudev',
  pass,
  zipBuffer,
  launch = true,
  installerPort = 80,
  ecpPort = 8060,
  timeoutMs = 15000,
}) {
  const cleanHost = validateRokuHost(host);
  if (!cleanHost) {
    throw new Error('ROKU_HOST invalido. Informe um IP ou hostname da Roku TV (sem http://).');
  }
  const cleanUser = String(user || '').trim() || 'rokudev';
  if (!pass) {
    throw new Error('ROKU_PASS nao informado.');
  }
  if (!Buffer.isBuffer(zipBuffer) || zipBuffer.length === 0) {
    throw new Error('Pacote ZIP vazio.');
  }

  const installUri = '/plugin_install';
  const hostname = cleanHost.startsWith('[') && cleanHost.endsWith(']')
    ? cleanHost.slice(1, -1)
    : cleanHost;

  let challengeRes;
  try {
    challengeRes = await sendHttpRequest({
      hostname,
      port: installerPort,
      method: 'GET',
      path: installUri,
      headers: {},
      timeoutMs,
    });
  } catch (err) {
    throw new Error(
      `Nao foi possivel conectar ao instalador da Roku em ${cleanHost}:${installerPort} (${redactSecret(err.message, pass)}). Verifique o IP e o Modo Desenvolvedor.`,
    );
  }

  if (challengeRes.statusCode !== 401) {
    throw new Error(
      `Resposta inesperada ao solicitar autenticacao na Roku (HTTP ${challengeRes.statusCode}). Verifique se o Modo Desenvolvedor esta ativo.`,
    );
  }

  const wwwAuth = Array.isArray(challengeRes.headers['www-authenticate'])
    ? challengeRes.headers['www-authenticate'][0]
    : challengeRes.headers['www-authenticate'];
  const challenge = parseDigestChallenge(wwwAuth);

  const authHeader = buildDigestAuthHeader({
    method: 'POST',
    uri: installUri,
    username: cleanUser,
    password: pass,
    challenge,
  });

  const multipart = buildMultipartFormData(
    { mysubmit: 'Replace' },
    {
      name: 'archive',
      filename: 'stream-tv-roku.zip',
      contentType: 'application/zip',
      data: zipBuffer,
    },
  );

  let uploadRes;
  try {
    uploadRes = await sendHttpRequest({
      hostname,
      port: installerPort,
      method: 'POST',
      path: installUri,
      headers: {
        Authorization: authHeader,
        'Content-Type': multipart.contentType,
        'Content-Length': String(multipart.body.length),
      },
      body: multipart.body,
      timeoutMs,
    });
  } catch (err) {
    throw new Error(
      `Falha ao enviar o pacote para a Roku (${redactSecret(err.message, pass)}).`,
    );
  }

  if (uploadRes.statusCode === 401) {
    throw new Error(
      'Autenticacao recusada pela Roku (HTTP 401). Verifique ROKU_USER e ROKU_PASS.',
    );
  }

  const isSuccess =
    uploadRes.statusCode >= 200 &&
    uploadRes.statusCode < 300 &&
    /install\s+success|identical\s+to\s+previous\s+version/i.test(uploadRes.body);

  if (!isSuccess) {
    const details = extractPlainTextError(uploadRes.body, pass);
    throw new Error(
      `Falha ao instalar pacote na Roku (HTTP ${uploadRes.statusCode})${details ? `: ${details}` : '.'}`,
    );
  }

  const statusText = /identical\s+to\s+previous\s+version/i.test(uploadRes.body)
    ? 'Pacote identico a versao ja instalada na Roku.'
    : 'Pacote instalado com sucesso na Roku.';

  let launched = false;
  let launchWarning = '';

  if (launch) {
    try {
      const launchRes = await sendHttpRequest({
        hostname,
        port: ecpPort,
        method: 'POST',
        path: '/launch/dev',
        headers: { 'Content-Length': '0' },
        timeoutMs: Math.min(timeoutMs, 5000),
      });
      if (launchRes.statusCode >= 200 && launchRes.statusCode < 300) {
        launched = true;
      } else {
        launchWarning = `App instalado, mas nao foi possivel abri-lo automaticamente via ECP (HTTP ${launchRes.statusCode}).`;
      }
    } catch (err) {
      launchWarning = `App instalado, mas nao foi possivel abri-lo automaticamente via ECP (${redactSecret(err.message, pass)}).`;
    }
  }

  return {
    statusCode: uploadRes.statusCode,
    message: statusText,
    launched,
    launchWarning,
  };
}

export function checkBackendConnection(rawServerUrl, { timeoutMs = 7000 } = {}) {
  const origin = normalizeServerUrl(rawServerUrl);
  if (!origin) {
    return Promise.resolve({
      ok: false,
      statusCode: 400,
      error: 'URL invalida. Use exatamente http(s)://host[:port] (sem usuario, caminho, query ou fragmento).',
    });
  }

  const targetUrl = new URL('/api/media', origin);
  const client = targetUrl.protocol === 'https:' ? https : http;

  return new Promise((resolve) => {
    const req = client.request(
      targetUrl,
      {
        method: 'GET',
        headers: { Accept: 'application/json' },
      },
      (res) => {
        const chunks = [];
        res.on('data', (chunk) => chunks.push(chunk));
        res.on('end', () => {
          const code = res.statusCode ?? 0;
          if (code !== 200) {
            resolve({
              ok: false,
              statusCode: 502,
              error: `Backend respondeu HTTP ${code} em ${targetUrl.href}.`,
            });
            return;
          }

          try {
            const parsed = JSON.parse(Buffer.concat(chunks).toString('utf8'));
            if (!Array.isArray(parsed)) {
              resolve({
                ok: false,
                statusCode: 502,
                error: `Resposta recebida de ${targetUrl.href}, mas o JSON nao e uma lista de midias.`,
              });
              return;
            }
            resolve({
              ok: true,
              statusCode: 200,
              url: origin,
              mediaCount: parsed.length,
            });
          } catch {
            resolve({
              ok: false,
              statusCode: 502,
              error: `Resposta invalida (JSON esperado) em ${targetUrl.href}.`,
            });
          }
        });
      },
    );

    req.setTimeout(timeoutMs, () => {
      req.destroy(new Error(`tempo esgotado (${timeoutMs}ms)`));
    });

    req.on('error', (err) => {
      resolve({
        ok: false,
        statusCode: 502,
        error: `Nao foi possivel acessar ${targetUrl.href} (${err.message}). Confira se o backend esta ligado e a porta liberada no firewall.`,
      });
    });

    req.end();
  });
}

function sendJson(res, statusCode, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(statusCode, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    'Content-Length': Buffer.byteLength(body),
  });
  res.end(body);
}

export function createGuideServer({ guideHtmlPath, timeoutMs = 7000 }) {
  return http.createServer(async (req, res) => {
    const reqUrl = new URL(req.url || '/', 'http://127.0.0.1');

    if (reqUrl.pathname === '/' || reqUrl.pathname === '/setup-guide.html') {
      if (req.method !== 'GET' && req.method !== 'HEAD') {
        sendJson(res, 405, { ok: false, error: 'Metodo nao permitido.' });
        return;
      }

      try {
        const html = fs.readFileSync(guideHtmlPath);
        res.writeHead(200, {
          'Content-Type': 'text/html; charset=utf-8',
          'Cache-Control': 'no-store',
          'Content-Length': html.length,
        });
        if (req.method === 'HEAD') {
          res.end();
        } else {
          res.end(html);
        }
      } catch {
        sendJson(res, 500, { ok: false, error: 'Nao foi possivel carregar setup-guide.html.' });
      }
      return;
    }

    if (reqUrl.pathname === '/api/check-backend') {
      if (req.method !== 'GET') {
        sendJson(res, 405, { ok: false, error: 'Metodo nao permitido.' });
        return;
      }

      const target = reqUrl.searchParams.get('url') ?? '';
      const result = await checkBackendConnection(target, { timeoutMs });
      sendJson(res, result.statusCode, result);
      return;
    }

    sendJson(res, 404, { ok: false, error: 'Rota nao encontrada.' });
  });
}
