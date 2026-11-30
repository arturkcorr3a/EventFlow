# Design

## Context

Motivação e escopo em `proposal.md`; comportamento esperado em `specs/pipeline-ci/spec.md`. As decisões da pipeline (D1 a D9) estão em `openspec/changes/archive/2026-11-27-us-10-pipeline-ci/design.md`, e as do ambiente em `openspec/changes/archive/2026-11-26-us-09-ambiente-docker-compose/design.md`.

O que o estágio 6 encontra pronto:

- `docker-compose.yml` com projeto `eventflow`: sete imagens construídas a partir do repositório (`iam`, `inventario`, `checkout`, `emissao`, `telemetria`, `gateway` e `spa`, esta com o argumento `VITE_API_URL`) e sete imagens de terceiros (PostgreSQL, Redis, Kafka, `kafka-init`, kafka-ui, Mailpit e Keycloak). Todos os contêineres de longa duração têm healthcheck, e `docker compose up -d --wait` só termina quando estão saudáveis.
- `.env.example` com valores fictícios para todas as variáveis; sem `.env`, o Compose recusa a subida.
- `scripts/check-environment.sh`: sem opção, faz só verificações de leitura sobre o ambiente que está de pé (saúde dos contêineres, `/actuator/health`, bancos e isolamento, tópicos, realm do Keycloak, CORS, SPA) e para na primeira falha. Usa `curl` e `python3` no host, presentes nos runners do GitHub.
- No `ci.yml`, o job `images` (estágio 5) constrói a imagem de cada componente alterado com cache `gha` no escopo do componente (`iam`, ..., `gateway`, `frontend`). Os pushes em `develop` também gravam esse cache, e um PR para `develop` lê o cache da branch base.

## Goals / Non-Goals

**Goals:**

- Detectar no PR uma mudança que impede o ambiente completo de subir saudável.
- Reaproveitar o que o estágio 5 já construiu, para o estágio não refazer o build Maven de todos os serviços a cada PR.
- Deixar o diagnóstico de uma falha disponível sem precisar subir o ambiente localmente.

**Non-Goals:**

- Rodar os cenários destrutivos (`--full`).
- Testes de ponta a ponta das funcionalidades (ainda não há fluxos de negócio implementados).
- Smoke test no `release.yml`.

## Decisions

### D1. Quando o estágio roda

O job `changes` ganha o filtro `environment` (`docker-compose.yml`, `.env.example`, `infra/**` e `scripts/check-environment.sh`) e o expõe como saída. O `smoke-test` roda quando a lista de componentes alterados não está vazia ou quando `environment` é verdadeiro. Uma mudança na pipeline seleciona todos os componentes (D2 da US-10) e, portanto, também roda o estágio 6.

O filtro `environment` não entra no `scripts/ci-components.sh`: ele não seleciona componentes, só liga o estágio 6.

Alternativa considerada: rodar o estágio 6 em todo PR. Descartada porque um PR só de documentação levaria alguns minutos a mais sem testar nada novo, e o D2 da US-10 já estabeleceu que esse PR não executa estágios.

### D2. Uma execução para o sistema inteiro, depois do estágio 5

O `smoke-test` não tem matriz: depende de `changes` e `images` e roda uma vez. Ele só roda se o estágio 5 passou, ou se o estágio 5 foi pulado porque nenhum componente mudou (mudança só no ambiente). Se o estágio 5 foi pulado porque um teste falhou antes, o `smoke-test` também é pulado; o `ci-ok` já falha pelo estágio que falhou.

O `ci-ok` passa a incluir o `smoke-test` nos `needs`, e o `publish` passa a depender dele em vez de `images`, como no fluxograma da seção 3 do documento.

### D3. Imagens construídas com `bake` a partir do `docker-compose.yml`

O estágio usa `docker/bake-action` com o próprio `docker-compose.yml` como definição, `load: true` e, para cada uma das sete imagens, `cache-from` no escopo `gha` do componente (o `spa` do Compose lê o escopo `frontend`) e a tag `eventflow-<serviço>`. Essa é a tag que o Compose usa para um serviço com `build` no projeto `eventflow`, então em seguida o `docker compose up --no-build` usa as imagens recém-construídas.

O `source` é o diretório de trabalho (`.`), não o contexto Git que a action usa por padrão, porque o `.env` copiado do exemplo não está no repositório e o Compose precisa dele para interpolar o arquivo. O estágio não grava cache (`cache-to`): quem grava é o estágio 5, e o `spa` difere da imagem do estágio 5 só pelo argumento `VITE_API_URL`.

Com cache, as imagens dos componentes que não mudaram saem do cache de `develop`, e as dos componentes alterados saem do cache que o estágio 5 acabou de gravar.

Alternativas consideradas:

- `docker compose up --build` sem cache: refaz o build Maven dos seis projetos a cada PR.
- Exportar as imagens do estágio 5 como artefato: o estágio 5 só constrói os componentes alterados, e as imagens têm centenas de MB cada.
- Baixar do GHCR as imagens `develop` dos componentes não alterados: depende de a publicação de `develop` estar em dia e acrescenta login e permissão de leitura de pacotes ao job.

### D4. Comandos e limites de tempo

1. `cp .env.example .env`.
2. Build das imagens (D3).
3. `docker compose up -d --wait --wait-timeout 300 --no-build`. Os sete healthchecks costumam ficar verdes em pouco mais de um minuto; o limite cobre um runner mais lento sem deixar um contêiner travado prender o job até o *timeout* do GitHub.
4. `scripts/check-environment.sh`, sem `--full`.

O job tem `timeout-minutes: 30`.

### D5. Diagnóstico de falha

Se qualquer passo depois da subida falhar, um passo com `if: failure()` grava `docker compose ps -a` e `docker compose logs --no-color --timestamps` em `compose-logs/` e publica o diretório como o artefato `compose-logs`, que é o artefato do estágio 6 na tabela do documento. O `ps -a` também vai para o log do job, para a causa mais comum (contêiner `unhealthy` ou `exited`) aparecer sem baixar nada.

O runner é descartável, então o job não derruba o ambiente no fim.

### D6. Como os cenários são verificados

Como na US-10 (D9):

- **Ambiente saudável:** a execução do próprio PR, que altera a pipeline e por isso roda o estágio 6 com todos os componentes.
- **Contêiner não fica saudável:** um PR de teste a partir desta branch, com um healthcheck quebrado no `docker-compose.yml`, fechado sem merge. O `ci-ok` precisa falhar e o artefato `compose-logs` precisa existir.
- **PR só de documentação e mudança só no ambiente:** dependem de o `ci.yml` novo já estar em `develop`, porque um PR de teste a partir desta branch sempre altera a pipeline e seleciona tudo. São verificados depois do merge, nos PRs de teste já previstos como pendência da US-10.
- **Publicação depois do smoke test:** a execução do push em `develop` depois do merge.

## Risks / Trade-offs

- [Mais tempo em todo PR que altera código] → o estágio roda uma vez, com cache; a estimativa é de 3 a 5 minutos.
- [Memória do runner: o ambiente usa cerca de 4,3 GB logo após a subida] → cabe nos runners padrão do GitHub para repositórios privados (2 vCPUs e 8 GB); se faltar memória, os logs do D5 mostram o contêiner morto pelo sistema.
- [Uma imagem de terceiro indisponível no registro reprova o PR sem relação com a mudança] → as versões são fixas no `docker-compose.yml`; a falha aparece no log do `docker compose up` e some ao rodar o job de novo.
- [O cache de `develop` ainda não existe para um componente] → o `bake` faz o build completo; o estágio fica mais lento, mas não falha.

## Migration Plan

1. Implementar no `ci.yml`, verificar com o actionlint e com o mesmo `bake` e `docker compose up --no-build` localmente.
2. Abrir o PR para `develop` e verificar o estágio na execução do próprio PR e num PR de teste com o ambiente quebrado.
3. Depois do merge, verificar a publicação dependente do estágio 6 e os cenários de PR só de documentação e de mudança só no ambiente.
