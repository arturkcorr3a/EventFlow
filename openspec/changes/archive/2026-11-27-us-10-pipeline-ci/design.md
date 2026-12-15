# Design

## Context

Motivação e escopo em `proposal.md`; comportamento esperado em `specs/pipeline-ci/spec.md`. O repositório ainda não tem workflows, só templates de PR e issue e o `CODEOWNERS` em `.github/`.

O que a pipeline encontra pronto, vindo da US-11:

- Sete componentes, cada um um projeto independente: `iam`, `inventario`, `checkout`, `emissao`, `telemetria` e `gateway` em `services/<nome>/` (Java 21, Spring Boot 4.1, Maven Wrapper), e a SPA em `frontend/` (React, Vite, Node 24). `services/_template/` tem marcadores no lugar dos nomes e não compila diretamente.
- Nos POMs: Spotless (google-java-format), Checkstyle (`google_checks.xml`, `violationSeverity` `warning`), Surefire, Failsafe para `*IT` e JaCoCo com `prepare-agent`, `report` e a execução `domain-coverage` (`check` com 70% de linhas em `br/pucrs/eventflow/<servico>/domain/**`), ambas na fase `verify`. O gateway não tem pacote `domain` e só gera o relatório; também não tem Failsafe nem `*IT`, porque os seus testes com WireMock rodam no Surefire.
- Na SPA: `npm run lint`, `npm run build` (`tsc -b && vite build`) e `npm test` (`vitest run`).
- Dockerfiles multi-stage em cada componente; o build de cada serviço não roda testes.

Restrições: `docs/pipeline-desenvolvimento.md` é a fonte de verdade dos estágios, gatilhos e nomes; `docs/processo-gcs.md` define o formato do título do PR (seção 7.1) e diz que etapa não implementada não pode aparecer como aprovada (seção 8).

## Goals / Non-Goals

**Goals:**

- Cada estágio do doc corresponde a um job identificável no GitHub, para que a falha aponte o estágio e o componente.
- Um PR que não toca nenhum componente termina em segundos, com `ci-ok` verde.
- Adicionar o estágio 6 depois deve exigir só um job novo e a sua entrada em `needs`, sem reorganizar os demais.

**Non-Goals:**

- Smoke test com Docker Compose (estágio 6): pendente até o merge do PR #11 (US-09), marcado com `TODO` no `ci.yml`.
- Workflow de testes de carga (`carga.yml`).
- Gate de cobertura na SPA e no gateway.
- Validar `services/_template/` gerando um serviço na pipeline.
- Configurar o ruleset no GitHub como código.

## Decisions

### D1. Um job por estágio, com matriz por componente

O `ci.yml` tem os jobs abaixo. Os jobs por componente usam `strategy.matrix` alimentada pelo job `changes` e `fail-fast: false`, para que a falha de um componente não esconda a de outro.

| Job | Estágio do doc | Matriz | Depende de |
|---|---|---|---|
| `changes` | 0 | — | — |
| `pr-title` | 0 | — | — (só em PR para `develop`) |
| `build` | 1 e 2 | componentes alterados | `changes` |
| `unit-tests` | 3 | componentes alterados | `build` |
| `integration-tests` | 4 | serviços de domínio alterados | `build` |
| `images` | 5 | componentes alterados | `unit-tests`, `integration-tests` |
| `coverage-report` | relatório do 3 | — | `unit-tests` |
| `publish` | 7 | componentes alterados | `images` (só em push em `develop`) |
| `ci-ok` | check agregador | — | todos os anteriores, exceto `publish` |

Lint e compilação ficam no mesmo job, em passos sequenciais: são rápidos, e separá-los dobraria o setup do Java e o download de dependências sem ganho de paralelismo, porque a compilação depende do lint. Os estágios 3 e 4 são jobs separados para rodarem em paralelo, como o doc pede na seção 3.1.

Alternativas consideradas:

- **Um job por componente com todos os estágios em sequência (`./mvnw verify`):** menos jobs e menos setup, mas unitários e integração deixam de rodar em paralelo e a falha só aparece como "build do inventario falhou", sem dizer o estágio.
- **Workflows separados por componente:** duplica o YAML sete vezes e impede um `ci-ok` único.

### D2. Seleção dos componentes no job `changes`

`dorny/paths-filter` com um filtro por componente (`services/<nome>/**`, `frontend/**`) e um filtro `pipeline` (`.github/workflows/**` e os scripts da pipeline). O script `scripts/ci-components.sh`, que guarda o catálogo dos sete componentes e pode ser rodado localmente, transforma a lista de filtros acionados em três saídas JSON:

- `components`: objetos `{name, path, kind, domain}`, com `kind` `maven` ou `node` e `domain` verdadeiro só nos cinco serviços de domínio, para `build`, `unit-tests`, `images` e `publish`;
- `maven`: só os objetos `maven`, para o relatório de cobertura;
- `integration`: só os objetos com `domain` verdadeiro, para `integration-tests`, já que só esses têm Failsafe e `*IT`.

Se o filtro `pipeline` acionar, as listas recebem todos os componentes. Os jobs de matriz têm `if:` com lista não vazia, porque o GitHub reprova uma matriz vazia. O mesmo `domain` decide se o `unit-tests` roda o gate de cobertura.

Em `pull_request`, a base da comparação é o branch de destino; em `push` em `develop`, é o commit anterior do push. O padrão do `paths-filter` em push é comparar com a branch padrão do repositório (`main`), então o job passa `base: ${{ github.ref }}`, que o filtro ignora em `pull_request`.

### D3. Comandos de cada estágio

Componentes Maven (`working-directory` no `path` do componente, `actions/setup-java` com Temurin 21 e `cache: maven`):

- `build`: `./mvnw -B spotless:check checkstyle:check` e depois `./mvnw -B test-compile`.
- `unit-tests`: `./mvnw -B test jacoco:report`, e nos serviços com `domain: true`, `./mvnw -B jacoco:check@domain-coverage` em seguida. O `@domain-coverage` reaproveita a execução já configurada no POM, com o mesmo `include` e o mesmo mínimo, sem duplicar a regra no workflow.
- `integration-tests`: `./mvnw -B test-compile failsafe:integration-test failsafe:verify`, que roda só os `*IT` sem repetir os unitários.

SPA (`actions/setup-node` com Node 24 e `cache: npm`; `npm ci` antes de cada estágio):

- `build`: `npm run lint` e depois `npm run build`.
- `unit-tests`: `npm test`.

Todos: `images` roda `docker/build-push-action` com o contexto do componente, `push: false` e cache `type=gha` com escopo por componente.

Consequência: a cobertura do gate em CI conta só os testes unitários, enquanto o `./mvnw verify` local soma também os `*IT`, porque o `argLine` do JaCoCo vale para os dois plugins. Isso é intencional: o doc (seção 3.3, antes 3.2) pede 70% de cobertura das máquinas de estado por testes unitários. O CI é o critério mais restritivo; se passar no CI, passa local.

Alternativa considerada: rodar `./mvnw verify` nos dois jobs, com `-DskipITs` num e um filtro de testes no outro. Mais frágil e roda as fases do JaCoCo duas vezes.

### D4. Relatório de cobertura

Cada `unit-tests` Maven envia como artefato (com `if: always()`) o `target/site/jacoco/` e os relatórios do Surefire. O job `coverage-report` (`if: always()` e lista `maven` não vazia) baixa os `jacoco.csv` e roda `scripts/coverage-report.sh`, que gera uma tabela Markdown com uma linha por serviço: cobertura de linhas do pacote `domain`, cobertura total e resultado do gate (`✅`, `❌` ou `—` quando o pacote `domain` não tem linhas executáveis ou o serviço não tem domínio). O script lê os CSVs com `awk`, seguindo o padrão de `scripts/` em shell.

A tabela vai para `$GITHUB_STEP_SUMMARY` e, em PRs, para `marocchino/sticky-pull-request-comment` com um `header` fixo, que cria o comentário na primeira execução e o substitui nas seguintes. O job pede `pull-requests: write`; os demais ficam com `contents: read`.

Alternativas consideradas:

- **`actions/github-script` procurando o comentário por um marcador HTML:** mesmo resultado, com mais código nosso para manter.
- **Uma action de cobertura de terceiros que lê o XML do JaCoCo:** não separa o pacote `domain` da cobertura total, que é justamente o número do gate.

### D5. Validação do título só em PRs para `develop`

O job `pr-title` roda em `pull_request` com `base_ref == 'develop'` e compara `github.event.pull_request.title` (passado por variável de ambiente, nunca interpolado no script) com `^(feat|fix|docs|test|refactor|chore): US-[0-9]{2,} .+`. O workflow escuta `pull_request` com `types: [opened, synchronize, reopened, edited]`, para revalidar quando o título muda.

Isso se afasta do doc, que fala em validar "o título do PR" sem restringir o destino. A restrição vem do `processo-gcs.md` (7.1 e 7.2): o formato existe porque o título vira a mensagem do squash, e o PR de entrega para `main` usa merge commit. O doc será ajustado para dizer isso.

O evento `edited` também dispara quando só a descrição muda; o `concurrency` (D7) cancela a execução anterior, e o `changes` filtra os componentes, então o custo é pequeno.

### D6. `ci-ok` como agregador

Job com `if: always()` e `needs` em todos os jobs de validação. Um passo de shell lê `toJSON(needs)` e falha se algum `result` for `failure` ou `cancelled`; `skipped` conta como sucesso, que é o que permite o PR só de documentação passar. O `publish` fica fora do `needs`, porque roda só depois do merge e não deve atrasar o check.

Alternativa considerada: exigir cada job no ruleset. Não funciona com matriz filtrada, porque um job pulado por falta de mudança fica pendente para sempre.

### D7. Publicação, permissões e concorrência

- `publish` roda só em `push` em `develop`, com `packages: write`, login no GHCR com o `GITHUB_TOKEN` e `docker/build-push-action` com `push: true`, tags `develop` e `sha-<7 primeiros caracteres>` e o mesmo cache `gha` do `images`, para não recompilar. O nome é `ghcr.io/arturkcorr3a/eventflow-<componente>`; a SPA vira `eventflow-frontend`, igual ao diretório.
- Hoje o `publish` depende de `images`. Quando o estágio 6 entrar, ele passa a depender de `smoke-test`, como no fluxograma do doc. O `TODO` no `ci.yml` fica no lugar do job e diz isso.
- Permissões padrão do workflow: `contents: read`. Cada job eleva só o que usa.
- `concurrency` por workflow e ref, com `cancel-in-progress` só em PRs, para que um push em `develop` nunca seja cancelado no meio da publicação.
- Actions fixadas pela versão major atual: `actions/checkout@v7`, `actions/setup-java@v6`, `actions/setup-node@v7`, `actions/upload-artifact@v7`, `actions/download-artifact@v8`, `dorny/paths-filter@v4`, `docker/setup-buildx-action@v4`, `docker/login-action@v4`, `docker/build-push-action@v7`, `marocchino/sticky-pull-request-comment@v3`.

### D8. `release.yml` nas tags `pacote-*`

Gatilho `push` de tags `pacote-*`. Um primeiro job faz checkout com histórico completo e verifica que o commit da tag está em `origin/main` (`git merge-base --is-ancestor`); se não estiver, falha e os demais não rodam. Depois, uma matriz fixa com os sete componentes constrói e publica cada imagem com a tag da entrega, e um job final cria a Release com `gh release create "$TAG" --verify-tag --notes-from-tag`, que usa a mensagem da tag anotada, onde o GCS (seção 9) manda registrar conteúdo, documentos e limitações. Permissões: `packages: write` na matriz e `contents: write` na Release.

O `release.yml` não repete a validação: o commit chegou a `main` por um PR que já passou no `ci-ok`.

### D9. Como os cenários são verificados

Os cenários da spec descrevem o comportamento da própria pipeline, então o teste é uma execução real no GitHub Actions. A verificação usa:

- `actionlint` (pela imagem `rhysd/actionlint`) nos dois workflows antes de cada push;
- o próprio PR da US-10, que altera `.github/workflows/` e por isso exercita todos os componentes, o relatório e o `ci-ok`;
- um PR de teste em rascunho, a partir de uma branch descartável, com commits que provocam cada falha (formatação, ESLint, compilação, teste unitário, teste de integração, cobertura abaixo de 70%, Dockerfile quebrado, título fora do formato), fechado e apagado depois, com os links das execuções registrados no PR da US-10;
- `scripts/coverage-report.sh` com um teste em shell sobre CSVs de exemplo (acima, abaixo e sem domínio).

A publicação no GHCR só pode ser verificada depois do merge da US-10 em `develop`, e a da Release, na próxima tag de entrega. As duas ficam como verificação pós-merge, registrada no PR.

## Risks / Trade-offs

- [`needs` vale para o job inteiro, não por item da matriz: se o lint de um componente falha, os testes de todos os componentes são pulados] → o `ci-ok` falha de qualquer jeito, e o log do `build` mostra todos os componentes reprovados, porque a matriz usa `fail-fast: false`. Encadear por componente exigiria um job por componente e estágio.
- [Muitos jobs por PR (até 7 × 4 mais os agregadores) consomem minutos do Actions] → a matriz roda só para componentes alterados; o cache Maven, npm e `gha` reduz o setup; repositório público não tem limite de minutos.
- [O comentário de cobertura falha em PR vindo de fork, cujo token é só de leitura] → o grupo trabalha em branches do próprio repositório; o passo do comentário roda só quando o PR vem do mesmo repositório, e o resumo do job continua disponível.
- [`marocchino/sticky-pull-request-comment` é de terceiros e recebe token com escrita em PRs] → fixado pela versão, rodando num job isolado que só tem `pull-requests: write`.
- [Até o estágio 6 entrar, uma mudança que quebre o `docker-compose.yml` passa na pipeline] → registrado como pendência no Trello e no `ci.yml`; o `scripts/check-environment.sh` continua disponível para rodar à mão.
- [O check `ci-ok` só entra no ruleset depois de existir uma execução] → configurar o ruleset logo depois da primeira execução verde no PR da US-10, antes do merge.

## Migration Plan

1. Merge do PR da US-10 em `develop`, depois do PR #10, de onde esta branch saiu.
2. No ruleset `Main Protection`, exigir o check `ci-ok` em `main` e `develop`.
3. Depois do merge do PR #11 (US-09), adicionar o job `smoke-test` e trocar a dependência do `publish` de `images` para `smoke-test`.

Rollback: apagar ou desabilitar o workflow e tirar `ci-ok` do ruleset; nenhum código de produto depende da pipeline.
