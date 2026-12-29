# AGENTS.md

Diretrizes duradouras de arquitetura, limites e engenharia para qualquer agente ou colaborador atuando neste repositório.

## 1. Propósito do Sistema

Este monorepo implementa um servidor de streaming de vídeo sob demanda (VOD) em rede local, transmitindo arquivos de mídia do PC host para uma Smart TV **LG webOS**.

## 2. Limites do Monorepo

- **`backend/` (Java + Spring Boot):**
  - Detém o catálogo de mídia, metadados, validação de acesso ao sistema de arquivos, entrega de streams HTTP (Range Requests e HLS) e orquestração de processos externos de mídia (ex.: FFmpeg/ffprobe).
  - Não deve conter lógica de apresentação nem assumir detalhes internos do cliente.
- **`frontend/` (Angular):**
  - Detém a interface de usuário, reprodução de vídeo, navegação otimizada para TV e empacotamento para LG webOS.
  - Não acessa o sistema de arquivos do servidor nem implementa regras de transcoding.
- **`roku/` (BrightScript / SceneGraph, opcional):**
  - Cliente nativo opcional para Roku TV com empacotamento/sideload em Node.js sem dependências externas.
  - Consome exclusivamente os contratos HTTP do backend sem acessar o disco do servidor.
- **Fronteira de integração:**
  - `frontend/`, `roku/` e `backend/` comunicam-se exclusivamente por contratos HTTP explícitos (API REST + streams/manifests de mídia).

## 3. Invariantes Não-Negociáveis

1. **Segurança de sistema de arquivos (anti-Path Traversal):**
   - Todo acesso a mídia no disco deve resolver e normalizar o caminho real e validar estritamente que ele permanece dentro dos diretórios de biblioteca configurados.
   - Nunca aceitar ou concatenar caminhos arbitrários enviados pelo cliente; identificar mídias por IDs controlados pelo servidor.
2. **Streaming sem carga integral em memória:**
   - Vídeos nunca devem ser carregados integralmente em RAM.
   - A entrega deve usar streaming por faixas (`HTTP 206 Partial Content` / Range Requests) ou segmentos HLS sob demanda, respeitando cancelamentos quando o cliente desconecta.
3. **Execução segura e limpa de processos externos:**
   - Ferramentas externas (como FFmpeg/ffprobe) devem ser invocadas com lista explícita de argumentos — nunca montando comandos via shell.
   - Processos de transcoding e diretórios temporários/segmentos precisam de controle de ciclo de vida, limites/timeouts e limpeza garantida para evitar processos órfãos ou vazamento de disco.
4. **Compatibilidade real com LG webOS:**
   - Toda tela crítica da interface deve ser operável por controle remoto (foco visível, navegação por setas/D-Pad, confirmação e botão Voltar), além de ponteiro/mouse.
   - Priorizar formatos e codecs amplamente suportados pelo motor Chromium/player do webOS (como H.264 + AAC em MP4/HLS) em vez de depender de recursos experimentais de navegadores desktop.
5. **Desacoplamento de domínio e infraestrutura:**
   - Controllers/endpoints devem permanecer finos; regras de catálogo, seleção de mídia e políticas de streaming ficam em serviços testáveis, desacoplados de acesso direto ao disco e da invocação de binários externos.
6. **Dados privados fora do repositório:**
   - Nunca commitar arquivos de mídia pessoal, diretórios de cache/segmentos, caminhos locais específicos da máquina do desenvolvedor ou segredos/chaves de API.

## 4. Práticas de Trabalho e Verificação

- **Fonte da verdade:** consulte sempre os arquivos de build e configuração de cada módulo (ex.: `pom.xml`/`build.gradle`, `package.json`, manifestos webOS) para descobrir versões, dependências e comandos reais — nunca deduza versões de memória.
- **Fluxo Git e Pull Requests:**
  - `main` é a única branch permanente do repositório; **nunca** commitar ou executar `git push` diretamente na `main`.
  - Toda nova funcionalidade, correção ou alteração deve ser feita em uma branch dedicada criada a partir da `main` atualizada (ex.: `feat/...`, `fix/...`, `chore/...`, `docs/...`), validada com linters, build e testes, e enviada para a branch dedicada com **abertura direta do Pull Request** para a `main`.
  - Nunca burlar os hooks de qualidade (`--no-verify`).
- **Verificação proporcional à mudança:**
  - Alterações de regras de negócio, contratos HTTP, streaming por Range ou segurança de caminhos exigem testes automatizados cobrindo casos normais e de borda (ex.: tentativa de escape de diretório, ranges inválidos, mídia inexistente).
  - Antes de concluir uma tarefa, valide os linters, o build e os testes do(s) módulo(s) afetado(s).
- **Mudanças focadas:** mantenha alterações coesas, sem adicionar abstrações especulativas ou dependências desnecessárias.

## 5. Manutenção deste Arquivo

Atualize este `AGENTS.md` apenas quando um **princípio arquitetural, limite de módulo ou invariante** mudar. Não adicione aqui listas de tarefas, status de sprints, números de versão ou inventários voláteis de arquivos.
