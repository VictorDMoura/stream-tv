# stream-tv

Monorepo de streaming de vídeo sob demanda (VOD) para reproduzir mídia local do PC em uma Smart TV **LG webOS** na rede local.

## Stack

- **Backend (`backend/`):** Java + Spring Boot (catálogo de mídia, streaming HTTP Range / HLS e integração com FFmpeg).
- **Frontend (`frontend/`):** Angular (interface adaptada para TV e controle remoto, empacotável como app LG webOS).

## Estrutura do Monorepo

```text
stream-tv/
├── backend/       # API e servidor de streaming (Java / Spring Boot)
├── frontend/      # Cliente Web / LG webOS (Angular)
├── AGENTS.md      # Diretrizes arquiteturais e invariantes para agentes
└── README.md
```

## Escopo Inicial

1. Listagem de vídeos locais e streaming via **HTTP Range Requests (`206 Partial Content`)**.
2. Suporte a **HLS (`.m3u8`)** com FFmpeg para compatibilidade com múltiplos formatos e legendas.
3. Interface **10-foot UI** em Angular navegável pelo controle remoto e empacotada para **LG webOS**.
