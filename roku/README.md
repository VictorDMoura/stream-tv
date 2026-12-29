# Cliente nativo Roku TV

Cliente opcional em **BrightScript / SceneGraph** para reproduzir o catálogo do `stream-tv` diretamente em uma Roku TV na rede local, sem alterar `backend/` nem `frontend/`.

## Recursos

- Configuração do endereço do backend salva na própria TV (`roRegistrySection`), sem IP fixo no código.
- Diálogo de seleção de faixa de áudio quando a mídia possui múltiplas faixas (`GET /api/media/{id}`), com fallback automático para a faixa `0`.
- Reprodução HLS sob demanda via FFmpeg do backend.
- Scripts de empacotamento e instalação em Node.js puro (zero dependências externas), compatíveis com Windows, macOS e Linux e com ZIP usando caminhos POSIX (`/`).

## Início rápido

### Opção 1 — Guia interativo no navegador (recomendado: `npm run roku:guide`)

Na raiz do repositório, inicie o servidor local do guia:

```powershell
npm run roku:guide
```

Ele abre o guia em `http://127.0.0.1:4310` com endpoint same-origin (`GET /api/check-backend`) para testar a conexão com `GET /api/media` sem restrições de `file://` ou CORS. Você também pode abrir [setup-guide.html](setup-guide.html) diretamente offline para consultar o checklist, o simulador do Modo Desenvolvedor e gerar `roku/.env`.

### Opção 2 — Wizard interativo no terminal

Na raiz do repositório (com o Node.js instalado):

```powershell
npm run roku:setup
```

O assistente pergunta o IP da Roku TV, usuário/senha do Modo Desenvolvedor e a URL opcional do backend (sugerindo o IP local detectado), grava `roku/.env` (ignorado pelo Git) e oferece empacotar e instalar na TV.

## Variáveis de ambiente (`roku/.env`)

Use [roku/.env.example](.env.example) como referência. As variáveis do ambiente do sistema também têm precedência sobre o arquivo `.env`:

| Variável | Obrigatória | Padrão | Descrição |
| --- | --- | --- | --- |
| `ROKU_HOST` | Para deploy | — | IP ou hostname da Roku TV (sem `http://`). |
| `ROKU_USER` | Não | `rokudev` | Usuário do Modo Desenvolvedor da Roku TV. |
| `ROKU_PASS` | Para deploy | — | Senha definida ao ativar o Modo Desenvolvedor na TV. |
| `STREAMTV_SERVER_URL` | Não | `""` | URL padrão do backend embutida apenas no `.zip` gerado (também configurável na TV). |

## Scripts disponíveis (na raiz do monorepo)

```powershell
npm run roku:guide    # Abre o guia interativo local (com teste de conexão sem depender de file://)
npm run roku:setup    # Assistente interativo: cria roku/.env e opcionalmente instala na TV
npm run roku:package  # Gera roku/dist/stream-tv-roku.zip sem alterar arquivos rastreados
npm run roku:deploy   # Empacota, faz upload via HTTP Digest e abre o app via ECP
npm run roku:test     # Executa os testes unitários e de integração (node:test)
```

Para instalar sem abrir o aplicativo automaticamente na TV:

```powershell
node roku/scripts/roku-deploy.mjs --no-launch
```

## Controles na Roku TV

| Tecla | Ação |
| --- | --- |
| **OK** | Seleciona o título (abre escolha de áudio quando houver 2+ faixas). |
| **`*` (Opções)** | Abre menu com **Atualizar catálogo** e **Configurar servidor**. |
| **Replay** | Atualiza o catálogo imediatamente. |
| **Voltar** | Fecha o player (retorna ao catálogo) ou cancela diálogos abertos. |

## Endpoints HTTP consumidos

- `GET /api/media` — lista de títulos disponíveis no catálogo.
- `GET /api/media/{id}` — detalhes da mídia e lista `audioTracks`.
- `GET /api/media/{id}/hls/{audioIndex}/index.m3u8` — stream HLS da faixa de áudio escolhida.

## Privacidade

- Nunca commite `roku/.env` ou `roku/dist/stream-tv-roku.zip` (ambos já estão no `.gitignore`).
- Os scripts nunca imprimem `ROKU_PASS` em logs ou mensagens de erro.
- O código em `roku/source/config.brs` mantém `getDefaultServerUrl()` vazio; a URL informada em `STREAMTV_SERVER_URL` é injetada apenas na cópia empacotada dentro do `.zip`.
