# Proposal

## Why

A US-10 ([cartão no Trello](https://trello.com/c/TLxeOVhI)) entregou a pipeline com os estágios 0 a 5 e 7 e deixou o estágio 6 de `docs/pipeline-desenvolvimento.md` (*smoke test* com Docker Compose) como pendência, marcada com `TODO(US-09)` no `ci.yml`, porque o `docker-compose.yml` da US-09 ainda não estava em `develop`. Com o merge do PR #14, o `docker-compose.yml` e o `scripts/check-environment.sh` chegaram a `develop`.

Sem o estágio 6, um PR que quebre o ambiente completo (um `HEALTHCHECK`, uma variável que o serviço passou a exigir, a ordem do `depends_on`, a criação dos tópicos ou do realm) passa na pipeline e só é percebido quando alguém sobe o Compose. O documento justifica o estágio: o `docker-compose.yml` exigido pelo enunciado deve continuar subindo a cada mudança, e não só no dia da entrega.

Critério de aceitação da história que esta mudança completa:

2. Executa lint, testes unitários, testes de integração com Testcontainers e build de cada serviço e da SPA (o estágio 6 da fonte de verdade sobe essas imagens juntas).

## What Changes

- Job `smoke-test` (estágio 6) no `ci.yml`: constrói as imagens do Compose reaproveitando o cache do estágio 5, sobe o ambiente com `docker compose up -d --wait` e roda `scripts/check-environment.sh` sem `--full`. Em caso de falha, publica o estado e os logs dos contêineres como artefato.
- O job roda quando algum componente mudou ou quando mudou a definição do ambiente (`docker-compose.yml`, `.env.example`, `infra/` ou o próprio script de verificação), e não roda num PR só de documentação.
- O `ci-ok` passa a depender do `smoke-test`, e a publicação no GHCR (estágio 7) passa a depender dele em vez do estágio 5.
- Remoção do `TODO(US-09)` do `ci.yml` e atualização de `docs/pipeline-desenvolvimento.md` (tabela de estágios, jobs no GitHub Actions e estado atual).

Fora do escopo: os cenários destrutivos do `scripts/check-environment.sh --full` (queda do banco, persistência entre subidas, `down -v`), que levam cerca de 4 minutos e testam o Compose, não as mudanças de um PR; e o `release.yml`, que publica imagens de commits que já passaram pelo estágio 6 no PR.

## Capabilities

### New Capabilities

Nenhuma.

### Modified Capabilities

- `pipeline-ci`: dois requisitos novos, o *smoke test* do ambiente completo (com o efeito sobre o `ci-ok` e a publicação) e as regras de quando ele roda.

## Impact

- **Código:** `.github/workflows/ci.yml` (filtro `environment` no job `changes`, job `smoke-test`, `needs` do `publish` e do `ci-ok`).
- **Dependências externas:** `docker/bake-action`, para construir as imagens do `docker-compose.yml` com o cache `gha` dos jobs de imagem.
- **Tempo de PR:** alguns minutos a mais em todo PR que altera código ou o ambiente; o estágio roda uma vez, não por componente.
- **Documentos:** `docs/pipeline-desenvolvimento.md` (seções 3, 5 e 6).
- **Outras histórias:** resolve a pendência da US-10 registrada no Trello e no `ci.yml`; a partir daqui, as histórias que mexem no Compose (US-12 em diante, com Kafka, Redis e Keycloak) são validadas no PR.
