# stream-tv

Monorepo de streaming de vídeo sob demanda (VOD) para reproduzir mídia local do PC em uma Smart TV **LG webOS** na rede local.

## Stack

- **Backend (`backend/`):** Java 21 + Spring Boot (Maven Wrapper) — catálogo seguro, streaming **HTTP Range (`206 Partial Content`)** e base para HLS/FFmpeg.
- **Frontend (`frontend/`):** Angular — interface 10-foot UI navegável por controle remoto (D-Pad / tecla Voltar do webOS) e player HTML5.

## Estrutura do Monorepo

```text
stream-tv/
├── backend/       # API e servidor de streaming (Java / Spring Boot / Maven)
├── frontend/      # Cliente Web / LG webOS (Angular)
├── AGENTS.md      # Diretrizes arquiteturais e invariantes para agentes
└── README.md
```

## Como rodar localmente

1. Crie uma pasta `media/` na raiz do projeto (ignorada pelo Git) e coloque arquivos `.mp4` ou `.webm` dentro dela — ou aponte outra pasta com a variável `STREAMTV_MEDIA_DIRS`.
2. Inicie o backend:
   ```powershell
   cd backend
   .\mvnw.cmd spring-boot:run
   ```
3. Inicie o frontend acessível na rede local:
   ```powershell
   cd frontend
   npm run start:lan
   ```
4. Acesse no PC em `http://localhost:4200` ou pelo navegador da TV LG em `http://<IP-DO-PC>:4200`.

## Qualidade, Lint e Testes

Na primeira vez após clonar o repositório, instale as ferramentas da raiz para ativar o hook `pre-commit` do **Husky**:

```powershell
npm install
```

Comandos de verificação:

```powershell
# Todos os linters do monorepo (Checkstyle + ESLint + Prettier)
npm run lint

# Backend (compila, roda testes e Checkstyle)
cd backend
.\mvnw.cmd verify

# Frontend (ESLint, Prettier, testes e build)
cd frontend
npm run lint
npm run format:check
npm test -- --watch=false
npm run build
```

Ao abrir um Pull Request no GitHub, o workflow [ci.yml](.github/workflows/ci.yml) executa automaticamente todos esses checks de backend e frontend.
