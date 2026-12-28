import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import zlib from 'node:zlib';
import {
  buildDigestAuthHeader,
  buildRokuPackageEntries,
  createZipBuffer,
  deployZipToRoku,
  detectLanIpv4Addresses,
  formatEnvFile,
  injectServerUrlIntoConfigBrs,
  loadRokuEnv,
  normalizeServerUrl,
  parseDigestChallenge,
  parseEnvContent,
  validateRokuHost,
} from './lib/roku-tools.mjs';

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const rokuDir = path.resolve(scriptDir, '..');

function parseZipEntries(zipBuffer) {
  assert.equal(zipBuffer.readUInt32LE(0), 0x04034b50, 'magic bytes do cabecalho local PKZIP');
  const entries = [];
  let offset = 0;

  while (offset + 4 <= zipBuffer.length && zipBuffer.readUInt32LE(offset) === 0x04034b50) {
    const method = zipBuffer.readUInt16LE(offset + 8);
    const compressedSize = zipBuffer.readUInt32LE(offset + 18);
    const uncompressedSize = zipBuffer.readUInt32LE(offset + 22);
    const nameLen = zipBuffer.readUInt16LE(offset + 26);
    const extraLen = zipBuffer.readUInt16LE(offset + 28);
    const nameStart = offset + 30;
    const name = zipBuffer.subarray(nameStart, nameStart + nameLen).toString('utf8');
    const dataStart = nameStart + nameLen + extraLen;
    const rawData = zipBuffer.subarray(dataStart, dataStart + compressedSize);
    const data = method === 8 ? zlib.inflateRawSync(rawData) : rawData;

    assert.equal(data.length, uncompressedSize);
    entries.push({ name, data });
    offset = dataStart + compressedSize;
  }

  return entries;
}

test('parseEnvContent e formatEnvFile lidam com comentarios, aspas e caracteres especiais', () => {
  const parsed = parseEnvContent(
    [
      '# comentario',
      '',
      'ROKU_HOST=192.168.1.50',
      'ROKU_USER="rokudev"',
      "ROKU_PASS='segredo#123'",
      'STREAMTV_SERVER_URL=http://192.168.1.100:8080/',
    ].join('\n'),
  );

  assert.equal(parsed.ROKU_HOST, '192.168.1.50');
  assert.equal(parsed.ROKU_USER, 'rokudev');
  assert.equal(parsed.ROKU_PASS, 'segredo#123');
  assert.equal(parsed.STREAMTV_SERVER_URL, 'http://192.168.1.100:8080/');

  const formatted = formatEnvFile({
    host: '192.168.1.50',
    user: 'rokudev',
    pass: 'segredo#123',
    serverUrl: 'http://192.168.1.100:8080/',
  });
  const reparsed = parseEnvContent(formatted);
  assert.equal(reparsed.ROKU_HOST, '192.168.1.50');
  assert.equal(reparsed.ROKU_PASS, 'segredo#123');
  assert.equal(reparsed.STREAMTV_SERVER_URL, 'http://192.168.1.100:8080');

  assert.throws(() => formatEnvFile({ host: '192.168.1.50\nROKU_USER=evil', pass: 'x' }));
});

test('loadRokuEnv prioriza process.env sobre arquivo .env', () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'streamtv-roku-env-'));
  try {
    const envPath = path.join(tmpDir, '.env');
    fs.writeFileSync(
      envPath,
      'ROKU_HOST=192.168.1.50\nROKU_USER=rokudev\nROKU_PASS=fromfile\nSTREAMTV_SERVER_URL=http://192.168.1.10:8080\n',
    );

    const loaded = loadRokuEnv(envPath, {
      ROKU_HOST: '192.168.1.99',
      ROKU_PASS: '',
    });

    assert.equal(loaded.ROKU_HOST, '192.168.1.99');
    assert.equal(loaded.ROKU_USER, 'rokudev');
    assert.equal(loaded.ROKU_PASS, 'fromfile');
    assert.equal(loaded.STREAMTV_SERVER_URL, 'http://192.168.1.10:8080');
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('normalizeServerUrl e validateRokuHost validam entradas seguras', () => {
  assert.equal(normalizeServerUrl('192.168.1.100:8080/'), 'http://192.168.1.100:8080');
  assert.equal(normalizeServerUrl('https://tv.local:8443///'), 'https://tv.local:8443');
  assert.equal(normalizeServerUrl(''), '');
  assert.equal(normalizeServerUrl('ftp://192.168.1.100:21'), '');
  assert.equal(normalizeServerUrl('http://192.168.1.100:8080"'), '');
  assert.equal(normalizeServerUrl('http://192.168.1.100:8080 extra'), '');

  assert.equal(validateRokuHost('192.168.1.50'), '192.168.1.50');
  assert.equal(validateRokuHost('roku-sala.local'), 'roku-sala.local');
  assert.equal(validateRokuHost('[fe80::1]'), '[fe80::1]');
  assert.equal(validateRokuHost('http://192.168.1.50'), '');
  assert.equal(validateRokuHost('192.168.1.50/plugin_install'), '');
  assert.equal(validateRokuHost('192.168.1.50; rm -rf /'), '');
});

test('detectLanIpv4Addresses ordena IPs privados priorizando 192.168.x.x', () => {
  const ips = detectLanIpv4Addresses({
    lo: [{ family: 'IPv4', internal: true, address: '127.0.0.1' }],
    eth0: [
      { family: 'IPv6', internal: false, address: 'fe80::1' },
      { family: 'IPv4', internal: false, address: '10.0.0.25' },
    ],
    wlan0: [{ family: 4, internal: false, address: '192.168.1.40' }],
    vbox: [{ family: 'IPv4', internal: false, address: '172.20.0.5' }],
  });

  assert.deepEqual(ips, ['192.168.1.40', '10.0.0.25', '172.20.0.5']);
});

test('injectServerUrlIntoConfigBrs injeta apenas no retorno de getDefaultServerUrl()', () => {
  const configPath = path.join(rokuDir, 'source', 'config.brs');
  const original = fs.readFileSync(configPath, 'utf8');
  const updated = injectServerUrlIntoConfigBrs(original, 'http://192.168.1.100:8080/');

  assert.match(updated, /return\s+"http:\/\/192\.168\.1\.100:8080"/);
  assert.match(original, /return\s+""/, 'arquivo original no disco deve permanecer vazio');

  assert.throws(() => injectServerUrlIntoConfigBrs(original, 'http://bad"\nurl:8080'));
  assert.throws(() => injectServerUrlIntoConfigBrs('sub other()\nend sub', 'http://192.168.1.10:8080'));
});

test('buildRokuPackageEntries + createZipBuffer geram ZIP valido com caminhos POSIX', () => {
  const entries = buildRokuPackageEntries(rokuDir, 'http://192.168.1.100:8080');
  const zipBuffer = createZipBuffer(entries);
  const unzipped = parseZipEntries(zipBuffer);

  const names = unzipped.map((entry) => entry.name);
  for (const name of names) {
    assert.ok(!name.includes('\\'), `nao deve conter barra invertida: ${name}`);
  }

  for (const expected of [
    'manifest',
    'source/main.brs',
    'source/config.brs',
    'components/MainScene.xml',
    'components/MainScene.brs',
    'components/CatalogTask.xml',
    'components/CatalogTask.brs',
    'components/MediaDetailsTask.xml',
    'components/MediaDetailsTask.brs',
  ]) {
    assert.ok(names.includes(expected), `entrada obrigatoria ausente: ${expected}`);
  }

  const configEntry = unzipped.find((entry) => entry.name === 'source/config.brs');
  assert.ok(configEntry);
  assert.match(configEntry.data.toString('utf8'), /return\s+"http:\/\/192\.168\.1\.100:8080"/);

  assert.throws(() => createZipBuffer([{ name: '../escape.brs', data: Buffer.from('x') }]));
});

test('parseDigestChallenge e buildDigestAuthHeader suportam com e sem qop', () => {
  const challengeWithQop = parseDigestChallenge(
    'Digest realm="rokudev", nonce="abc123", qop="auth", algorithm=MD5',
  );
  const headerWithQop = buildDigestAuthHeader({
    method: 'POST',
    uri: '/plugin_install',
    username: 'rokudev',
    password: 'secret',
    challenge: challengeWithQop,
    nc: '00000001',
    cnonce: '0a4f113b',
  });
  assert.match(headerWithQop, /^Digest username="rokudev", realm="rokudev", nonce="abc123"/);
  assert.match(headerWithQop, /qop=auth, nc=00000001, cnonce="0a4f113b"/);

  const challengeNoQop = parseDigestChallenge('Digest realm="rokudev", nonce="xyz789"');
  const headerNoQop = buildDigestAuthHeader({
    method: 'POST',
    uri: '/plugin_install',
    username: 'rokudev',
    password: 'secret',
    challenge: challengeNoQop,
  });
  const md5 = (s) => crypto.createHash('md5').update(s).digest('hex');
  const expectedResponse = md5(`${md5('rokudev:rokudev:secret')}:xyz789:${md5('POST:/plugin_install')}`);
  assert.ok(headerNoQop.includes(`response="${expectedResponse}"`));
  assert.ok(!headerNoQop.includes('qop='));
});

test('deployZipToRoku realiza handshake Digest, upload multipart e launch ECP', async () => {
  const expectedUser = 'rokudev';
  const expectedPass = 's3nha-teste-privada';
  const realm = 'rokudev';
  const nonce = 'nonce-sintetico-123';
  const md5 = (s) => crypto.createHash('md5').update(s).digest('hex');
  let launched = false;
  let receivedUploadBytes = 0;

  const installerServer = http.createServer((req, res) => {
    const auth = req.headers.authorization || '';
    if (!auth.startsWith('Digest ')) {
      res.writeHead(401, {
        'WWW-Authenticate': `Digest realm="${realm}", nonce="${nonce}", qop="auth", algorithm=MD5`,
      });
      res.end('Unauthorized');
      return;
    }

    const matchResp = /response="([^"]+)"/.exec(auth);
    const matchNc = /nc=([^,\s]+)/.exec(auth);
    const matchCnonce = /cnonce="([^"]+)"/.exec(auth);
    const ha1 = md5(`${expectedUser}:${realm}:${expectedPass}`);
    const ha2 = md5(`${req.method}:${req.url}`);
    const expectedResp = md5(`${ha1}:${nonce}:${matchNc?.[1]}:${matchCnonce?.[1]}:auth:${ha2}`);

    if (matchResp?.[1] !== expectedResp) {
      res.writeHead(401, {
        'WWW-Authenticate': `Digest realm="${realm}", nonce="${nonce}", qop="auth", algorithm=MD5`,
      });
      res.end('Invalid credentials');
      return;
    }

    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => {
      receivedUploadBytes = Buffer.concat(chunks).length;
      res.writeHead(200, { 'Content-Type': 'text/html' });
      res.end('<html><body>Install Success.</body></html>');
    });
  });

  const ecpServer = http.createServer((req, res) => {
    if (req.method === 'POST' && req.url === '/launch/dev') {
      launched = true;
      res.writeHead(200);
      res.end('');
      return;
    }
    res.writeHead(404);
    res.end('');
  });

  await new Promise((resolve) => installerServer.listen(0, '127.0.0.1', resolve));
  await new Promise((resolve) => ecpServer.listen(0, '127.0.0.1', resolve));

  try {
    const installerPort = installerServer.address().port;
    const ecpPort = ecpServer.address().port;
    const zipBuffer = createZipBuffer([{ name: 'manifest', data: Buffer.from('title=StreamTV\n') }]);

    const okResult = await deployZipToRoku({
      host: '127.0.0.1',
      user: expectedUser,
      pass: expectedPass,
      zipBuffer,
      launch: true,
      installerPort,
      ecpPort,
      timeoutMs: 5000,
    });

    assert.equal(okResult.statusCode, 200);
    assert.equal(okResult.launched, true);
    assert.equal(launched, true);
    assert.ok(receivedUploadBytes > zipBuffer.length);

    const wrongPass = 'senha-errada-nao-deve-vazar';
    await assert.rejects(
      () =>
        deployZipToRoku({
          host: '127.0.0.1',
          user: expectedUser,
          pass: wrongPass,
          zipBuffer,
          launch: false,
          installerPort,
          ecpPort,
          timeoutMs: 5000,
        }),
      (err) => {
        assert.match(err.message, /401/);
        assert.ok(!err.message.includes(wrongPass), 'senha nao pode vazar na mensagem de erro');
        return true;
      },
    );
  } finally {
    await new Promise((resolve) => installerServer.close(resolve));
    await new Promise((resolve) => ecpServer.close(resolve));
  }
});

test('auditoria estatica dos arquivos BrightScript e SceneGraph', () => {
  const collectRokuSources = (dir) => {
    const files = [];
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const fullPath = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        files.push(...collectRokuSources(fullPath));
      } else if (entry.isFile() && (entry.name.endsWith('.brs') || entry.name.endsWith('.xml'))) {
        files.push(fullPath);
      }
    }
    return files;
  };

  const sourceFiles = [
    ...collectRokuSources(path.join(rokuDir, 'source')),
    ...collectRokuSources(path.join(rokuDir, 'components')),
  ];
  assert.ok(sourceFiles.length >= 6, 'esperados arquivos .brs/.xml em source/ e components/');

  const privateIpRegex =
    /\b(?:192\.168\.\d{1,3}\.\d{1,3}|10\.\d{1,3}\.\d{1,3}\.\d{1,3}|172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3})\b/;

  for (const filePath of sourceFiles) {
    const rel = path.relative(rokuDir, filePath).split(path.sep).join('/');
    const content = fs.readFileSync(filePath, 'utf8');

    if (filePath.endsWith('.brs')) {
      assert.ok(
        !/CreateObject\s*\(\s*"roContentNode"\s*\)/i.test(content),
        `${rel} nao deve usar CreateObject("roContentNode")`,
      );
      assert.ok(
        !/\.join\s*\(/i.test(content),
        `${rel} nao deve chamar .join() (inexistente em roArray no BrightScript)`,
      );
    }

    for (const [lineIdx, line] of content.split(/\r?\n/).entries()) {
      if (privateIpRegex.test(line)) {
        assert.ok(
          /ex\.:/i.test(line),
          `${rel}:${lineIdx + 1} contem IP privado fora de mensagem de exemplo (ex.:)`,
        );
      }
    }
  }

  const mainSceneXml = fs.readFileSync(path.join(rokuDir, 'components', 'MainScene.xml'), 'utf8');
  assert.match(
    mainSceneXml,
    /uri="pkg:\/source\/config\.brs"/,
    'MainScene.xml deve referenciar pkg:/source/config.brs',
  );
  assert.ok(
    !mainSceneXml.includes('focusFootprintBitmapUri=""'),
    'MainScene.xml nao deve desabilitar o indicador nativo de foco',
  );
});
