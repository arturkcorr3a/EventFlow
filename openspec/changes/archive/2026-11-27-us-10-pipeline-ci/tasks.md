# Tasks

Os grupos 1 a 5 correspondem aos itens do checklist `Tasks` do cartão no Trello (US-10.1 a US-10.5), indicados entre parênteses. Cada task de workflow é verificada com `docker run --rm -v "$PWD":/repo -w /repo rhysd/actionlint:latest` sem erros, além da verificação indicada.

## 1. Workflow com matriz por componente (US-10.1)

- [x] 1.1 Criar `.github/workflows/ci.yml` com os gatilhos (`pull_request` para `develop` e `main` com `opened`, `synchronize`, `reopened` e `edited`; `push` em `develop`), `permissions: contents: read` e `concurrency` com `cancel-in-progress` só em PR (D7); verificar com o actionlint
- [x] 1.2 Adicionar o job `changes` com `dorny/paths-filter` (um filtro por componente e o filtro `pipeline`) e o passo que gera as saídas JSON `components`, `maven` e `integration` com `name`, `path`, `kind` e `domain` (D2); verificar rodando o passo de shell localmente com listas de filtros de exemplo (só `inventario`, `frontend` + `checkout`, nenhum, `pipeline`) e conferindo o JSON
- [x] 1.3 Adicionar o job `pr-title` (só em PR para `develop`, título lido de variável de ambiente, mensagem de erro com o formato esperado) (D5); verificar a expressão regular localmente com `chore: US-10 criar pipeline de CI` (passa), `Pipeline de CI` e `feature: US-10 x` (falham)
- [x] 1.4 Adicionar o job `ci-ok` com `if: always()`, `needs` em todos os jobs de validação e a regra de `failure`/`cancelled` (D6), e o comentário `TODO` no lugar do estágio 6 explicando a dependência do PR #11 (US-09) e a troca do `needs` do `publish`; verificar com o actionlint e conferindo o `TODO` no arquivo

## 2. Lint e compilação (US-10.2)

- [x] 2.1 Adicionar o job `build` em matriz sobre `components`, com `fail-fast: false`, `if` de lista não vazia, setup de Java 21 (`cache: maven`) ou Node 24 (`cache: npm`) conforme `kind`, e os comandos de lint e compilação de D3; verificar rodando localmente os mesmos comandos em `services/iam`, `services/gateway` e `frontend`

## 3. Testes com Docker para os Testcontainers (US-10.3)

- [x] 3.1 Adicionar o job `unit-tests` em matriz sobre `components` (Maven: `./mvnw -B test jacoco:report`; SPA: `npm test`), enviando relatórios do Surefire e `target/site/jacoco/` como artefato com `if: always()`; verificar rodando `./mvnw -B test jacoco:report` em `services/iam` e conferindo `target/site/jacoco/jacoco.csv`
- [x] 3.2 Adicionar o job `integration-tests` em matriz sobre `integration` (serviços de domínio), com `./mvnw -B test-compile failsafe:integration-test failsafe:verify` e relatórios do Failsafe como artefato; verificar localmente em `services/iam` que só os `*IT` rodam e que um `*IT` falhando faz o comando sair com erro

## 4. Relatório de cobertura com gate de 70% (US-10.4)

- [x] 4.1 Adicionar ao `unit-tests` o passo `./mvnw -B jacoco:check@domain-coverage` nos serviços com `domain: true`; verificar localmente em `services/iam` que o comando passa e que, com `-Dcoverage.domain.minimum=1.01`, falha com a mensagem do JaCoCo
- [x] 4.2 Criar `scripts/coverage-report.sh`, que recebe os `jacoco.csv` e escreve a tabela Markdown (serviço, domínio, total, gate) (D4), e o teste `scripts/coverage-report.test.sh` com CSVs de exemplo acima de 70%, abaixo de 70% e sem linhas de domínio; verificar com `bash scripts/coverage-report.test.sh`
- [x] 4.3 Adicionar o job `coverage-report` (`if: always()`, baixa os artefatos, roda o script, escreve em `$GITHUB_STEP_SUMMARY` e, em PR do próprio repositório, atualiza o comentário fixo com `pull-requests: write`); verificar com o actionlint e rodando o script sobre os CSVs reais de `services/iam` e `services/gateway`

## 5. Build das imagens como verificação final (US-10.5)

- [x] 5.1 Adicionar o job `images` em matriz sobre `components`, dependente de `unit-tests` e `integration-tests`, com `docker/setup-buildx-action` e `docker/build-push-action` (`push: false`, cache `gha` por componente); verificar com `docker build` local de `services/iam` e `frontend`

## 6. Publicação

- [x] 6.1 Adicionar o job `publish` (só em `push` em `develop`, dependente de `images`, `packages: write`, login no GHCR, tags `develop` e `sha-<7>`, nome `ghcr.io/arturkcorr3a/eventflow-<componente>`) (D7); verificar com o actionlint e conferindo que a condição exclui `pull_request`
- [x] 6.2 Criar `.github/workflows/release.yml` para tags `pacote-*`: verificação de que o commit está em `origin/main`, matriz fixa dos sete componentes publicando com a tag da entrega e criação da Release com `--verify-tag --notes-from-tag` (D8); verificar com o actionlint e testando localmente o `git merge-base --is-ancestor` com um commit de `main` e um de fora

## 7. Documentação

- [x] 7.1 Atualizar `docs/pipeline-desenvolvimento.md`: na seção 3, tabela de estágios com os jobs reais, relatório de cobertura no resumo do job e no comentário do PR, validação de título só para `develop`, e cobertura do gate só por testes unitários; na seção 6, workflows implementados, estágio 6 pendente até o merge do PR #11 e check `ci-ok` a exigir no ruleset; verificar que os links relativos abrem e que o texto não descreve o estágio 6 como executado

## 8. Verificação integrada

- [x] 8.1 Publicar a branch, abrir o PR `chore: US-10 criar pipeline de CI` para `develop` e verificar que todos os jobs rodam para os sete componentes (o PR altera `.github/workflows/`), que o comentário de cobertura aparece e que `ci-ok` passa
- [x] 8.2 Em uma branch descartável com PR em rascunho, provocar cada falha (formatação Java, ESLint, compilação, teste unitário, `*IT`, cobertura abaixo de 70%, Dockerfile quebrado, título fora do formato) e verificar que cada uma reprova o estágio e o `ci-ok` esperados e que o comentário de cobertura é atualizado sem duplicar; registrar os links das execuções no PR da US-10, fechar o PR e apagar a branch
- [x] 8.3 Rodar `openspec validate us-10-pipeline-ci --strict` e verificar que a mudança é válida

## Workflow follow-up

- Exigir o check `ci-ok` em `main` e `develop` no ruleset `Main Protection`, depois da primeira execução verde no PR da US-10.
- Arquivar a mudança com `/opsx:archive` na própria branch, como último commit antes do merge, e incluir no mesmo PR.
- Marcar US-10.1 a US-10.5 no checklist do Trello conforme os grupos forem concluídos, colocar a etiqueta **Em revisão** e registrar o link do PR no cartão.
- Depois do merge: conferir a publicação das imagens no GHCR com as tags `develop` e `sha-<7>`.
- Depois do merge: abrir um PR só de `docs/` (todos os estágios por componente pulados e `ci-ok` verde) e um PR que altere um único serviço (matriz só com ele). Antes do merge isso não é verificável: um PR a partir de `develop` usa o workflow de `develop`, que ainda não existe, e qualquer PR a partir desta branch altera `.github/workflows/` e roda a matriz inteira. A seleção foi verificada localmente com `scripts/ci-components.sh`.
- Depois do merge do PR #11 (US-09): adicionar o job `smoke-test` (estágio 6) e trocar o `needs` do `publish` para ele, resolvendo o `TODO` do `ci.yml`.
- Na próxima tag `pacote-*`: conferir as imagens da entrega e a GitHub Release.
