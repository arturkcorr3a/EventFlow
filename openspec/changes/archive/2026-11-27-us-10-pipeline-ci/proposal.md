# Proposal

## Why

A US-10 ([cartão no Trello](https://trello.com/c/TLxeOVhI)) pede que cada PR e cada merge em `develop` rodem linters, testes e build, para detectar erros antes da integração. Desde a US-11, os serviços, o gateway e a SPA já têm lint, testes, cobertura e Dockerfile que rodam localmente, mas nada os executa automaticamente: a revisão depende de cada integrante lembrar de rodar os comandos, e o ruleset `Main Protection` não tem um check para exigir.

Critérios de aceitação da história:

1. O workflow roda em `pull_request` e em `push` para `develop`.
2. Executa lint, testes unitários, testes de integração com Testcontainers e build de cada serviço e da SPA.
3. Publica o relatório de cobertura e falha se a cobertura de domínio ficar abaixo de 70%.

A fonte de verdade do escopo é `docs/pipeline-desenvolvimento.md`, que vai além dos critérios do cartão: também prevê validação do título do PR, check agregador `ci-ok`, gatilho em PR para `main`, smoke test com Docker Compose, publicação das imagens no GHCR e GitHub Release nas tags `pacote-*`.

## What Changes

- `.github/workflows/ci.yml` com os estágios 0 a 5 e 7 da pipeline, disparado por `pull_request` para `develop` e `main` e por `push` em `develop`:
  - estágio 0: detecção dos componentes alterados (`dorny/paths-filter`) e validação do título dos PRs para `develop` no formato `tipo: US-nn descricao`;
  - estágios 1 e 2: lint (Spotless e Checkstyle; ESLint na SPA) e compilação, por componente, numa matriz;
  - estágios 3 e 4, em paralelo: testes unitários com gate de 70% de cobertura no pacote `domain`, e testes de integração com Testcontainers;
  - estágio 5: build da imagem Docker de cada componente alterado;
  - estágio 7: publicação das imagens no GHCR após o merge em `develop`, com as tags `develop` e `sha-<commit>`;
  - check agregador `ci-ok`, que passa quando todo estágio aplicável passou ou foi pulado por falta de mudança.
- Relatório de cobertura publicado como comentário no PR (atualizado a cada execução) e como resumo do job, com a cobertura de linhas do pacote `domain` e total de cada serviço.
- `.github/workflows/release.yml`: na tag `pacote-*`, publica as imagens de todos os componentes com a tag da entrega e cria a GitHub Release com o texto da tag anotada.
- **Pendente:** o estágio 6 (smoke test com `docker compose up -d --wait` e `scripts/check-environment.sh`) depende do `docker-compose.yml` da US-09 (PR #11), ainda fora de `develop`. Fica registrado como `TODO` no `ci.yml` e no cartão do Trello, para ser adicionado depois do merge do PR #11.
- Atualização de `docs/pipeline-desenvolvimento.md` com os jobs reais, a publicação da cobertura e o estado do estágio 6.

Fora do escopo: workflow de testes de carga (`carga.yml`, bônus, ainda sem testes de carga), cobertura da SPA e do gateway com gate (não têm pacote de domínio), e a configuração do check `ci-ok` no ruleset, que é feita no GitHub depois da primeira execução do workflow e não é um artefato versionado.

## Capabilities

### New Capabilities

- `pipeline-ci`: verificações automáticas a que todo PR e toda integração são submetidos (gatilhos, estágios, seleção dos componentes alterados, gate de cobertura, relatório, check agregador) e a publicação das imagens após o merge e nas entregas.

### Modified Capabilities

Nenhuma. `servico-base`, `api-gateway` e `spa-base` não mudam de comportamento; a pipeline só executa as verificações que esses projetos já têm.

## Impact

- **Código novo:** `.github/workflows/ci.yml`, `.github/workflows/release.yml` e um script que monta o relatório de cobertura a partir do `jacoco.csv` de cada serviço.
- **Dependências externas:** GitHub Actions (`actions/checkout`, `actions/setup-java`, `actions/setup-node`, `actions/upload-artifact`, `actions/download-artifact`, `dorny/paths-filter`, `docker/setup-buildx-action`, `docker/login-action`, `docker/build-push-action`) e o GitHub Container Registry.
- **Repositório no GitHub:** passa a ter o check `ci-ok` disponível para o ruleset `Main Protection` e pacotes `eventflow-<componente>` no GHCR.
- **Documentos:** `docs/pipeline-desenvolvimento.md` (seções 3 e 6).
- **Outras histórias:** a US-09 ganha o estágio 6 depois do merge do PR #11; as histórias funcionais da R1 passam a ser integradas só com a pipeline verde.
