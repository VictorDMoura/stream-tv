import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createGuideServer } from './lib/roku-tools.mjs';

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const guideHtmlPath = path.resolve(scriptDir, '..', 'setup-guide.html');
const requestedPort = Number(process.env.ROKU_GUIDE_PORT);
const initialPort =
  Number.isInteger(requestedPort) && requestedPort >= 1 && requestedPort <= 65535
    ? requestedPort
    : 4310;
const usedDefaultPort = initialPort === 4310 && !process.env.ROKU_GUIDE_PORT;

const server = createGuideServer({ guideHtmlPath });

function listenOn(port, allowFallback) {
  server.once('error', (err) => {
    if (allowFallback && err && err.code === 'EADDRINUSE') {
      console.warn(`[roku:guide] Porta ${port} ocupada; selecionando uma porta livre...`);
      listenOn(0, false);
      return;
    }
    console.error(`[roku:guide] Erro ao iniciar servidor local: ${err.message}`);
    process.exit(1);
  });

  server.listen(port, '127.0.0.1', () => {
    const address = server.address();
    const activePort = typeof address === 'object' && address ? address.port : port;
    console.log(`[roku:guide] Guia interativo disponivel em: http://127.0.0.1:${activePort}`);
    console.log('[roku:guide] Pressione Ctrl+C para encerrar.');
  });
}

listenOn(initialPort, usedDefaultPort);
