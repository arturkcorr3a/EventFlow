# Proposal

## Why

A US-11 ([cartão no Trello](https://trello.com/c/8l8hIpPL)) pede um modelo comum de microsserviço, um API Gateway e a SPA inicial, para que cada módulo comece com a mesma estrutura. Hoje `services/` e `frontend/` têm só READMEs. Sem esse esqueleto, as histórias funcionais da R1 (E2 a E5), a pipeline de CI (US-10) e o ambiente Docker Compose (US-09) não têm o que compilar, testar ou subir.

Critérios de aceitação da história:

1. Cada serviço tem camadas de borda, casos de uso, domínio e repositório, endpoint de saúde e logs estruturados.
2. O gateway roteia as chamadas da SPA para os serviços.
3. A SPA tem rotas, layout e cliente HTTP configurados.

## What Changes

- Modelo de microsserviço (Java 21, Spring Boot, Maven) com as camadas da arquitetura C4 nível 3 (`api`, `application`, `domain`, `persistence`, `messaging`, `workers`), health check, logs em JSON, configuração por variáveis de ambiente, Flyway com migração base e Dockerfile. Inclui um script que gera um serviço a partir do modelo.
- Os cinco serviços gerados a partir do modelo: `iam`, `inventario`, `checkout`, `emissao` e `telemetria`, cada um ligado ao seu próprio banco (`<servico>_db`).
- API Gateway com Spring Cloud Gateway em `services/gateway/`: roteamento por prefixo `/api/<servico>/**`, `/ws/**` para a Emissão, CORS configurável, health check e logs em JSON.
- SPA em React com TypeScript em `frontend/`: rotas iniciais com páginas provisórias, layout comum, cliente HTTP apontando para o gateway, lint e testes.
- `.gitignore` na raiz e atualização dos documentos que registram o estado da implementação e as escolhas tecnológicas (arquitetura C4, pipeline, processo de IA, READMEs).

Fora do escopo: entidades de domínio e tabelas técnicas (`OUTBOX`, `EVENTO_PROCESSADO`, `CHAVE_IDEMPOTENCIA`), validação de JWT e integração com o Keycloak (US-13/14), Kafka e Redis, `docker-compose.yml` (US-09) e workflows do GitHub Actions (US-10).

## Capabilities

### New Capabilities

- `servico-base`: comportamento operacional comum a todo microsserviço de domínio: health check, logs estruturados, configuração por ambiente, exposição restrita do Actuator e migrações do próprio banco na inicialização.
- `api-gateway`: ponto único de entrada da SPA: roteamento HTTP e WebSocket para os serviços, política de CORS, respostas para rota inexistente e para serviço indisponível.
- `spa-base`: estrutura de navegação da SPA: rotas, layout comum, página de rota inexistente e cliente HTTP para o gateway.

### Modified Capabilities

Nenhuma. `openspec/specs/` ainda está vazio.

## Impact

- **Código novo:** `services/_template/`, `services/{iam,inventario,checkout,emissao,telemetria}/`, `services/gateway/`, `frontend/`, `scripts/new-service.sh`.
- **Dependências:** Spring Boot 4.1, Spring Cloud 2025.1 (Gateway), Flyway, PostgreSQL JDBC, Testcontainers, ArchUnit; Vite, React, React Router, Vitest, ESLint.
- **Documentos:** `docs/arquitetura-c4.md` (seções 4.1 e 9: gateway em `services/gateway/` e SPA em React), `docs/pipeline-desenvolvimento.md` (seção 6), `docs/processo-desenvolvimento-ia.md` (seção 7: `context` do OpenSpec preenchido), `services/README.md` e `frontend/README.md`.
- **Outras histórias:** a US-09 passa a ter imagens e health checks para orquestrar; a US-10 passa a ter projetos para lint, build, testes e cobertura. Até a US-09, cada serviço roda localmente apontando para um PostgreSQL definido nas variáveis de ambiente.
