# Tasks

Completa o estágio 6 da US-10, deixado como pendência no cartão do Trello e no `ci.yml`. Cada task de workflow é verificada com `docker run --rm -v "$PWD":/repo:Z -w /repo rhysd/actionlint:latest -no-color` sem erros, além da verificação indicada.

## 1. Seleção do estágio

- [x] 1.1 Adicionar ao job `changes` o filtro `environment` (`docker-compose.yml`, `.env.example`, `infra/**`, `scripts/check-environment.sh`) e a saída `environment` (D1); verificar conferindo que o `scripts/ci-components.sh` não muda e que a saída vem de `steps.filter.outputs.environment`

## 2. Job `smoke-test`

- [x] 2.1 Adicionar o job `smoke-test` no lugar do `TODO(US-09)`, dependente de `changes` e `images`, com a condição do D1 e do D2 e `timeout-minutes: 30`; verificar com o actionlint e conferindo que o `TODO` saiu do arquivo
- [x] 2.2 Construir as imagens com `docker/bake-action` sobre o `docker-compose.yml` (`source: .`, `load: true`, tag `eventflow-<serviço>` e `cache-from` do escopo do componente, com `spa` lendo `frontend`) e subir com `docker compose up -d --wait --wait-timeout 300 --no-build` seguido de `scripts/check-environment.sh` (D3, D4); verificar localmente com `docker buildx bake` com as mesmas tags, `docker compose up --no-build` e o script passando. Feito: o `bake` local gerou as sete imagens `eventflow-<serviço>:latest`; a subida local foi interrompida por outra sessão usando o mesmo projeto `eventflow` do Compose, então a subida e o script ficam verificados na task 4.1
- [x] 2.3 Gravar `docker compose ps -a` e `docker compose logs` em `compose-logs/` e publicar o artefato `compose-logs` quando o job falha (D5); verificar com o actionlint e no PR de teste da task 4.2

## 3. Ordem entre estágios

- [x] 3.1 Incluir o `smoke-test` nos `needs` do `ci-ok` e trocar o `needs` do `publish` de `images` para `smoke-test` (D2); verificar com o actionlint e conferindo que o `publish` ainda exige push em `develop` e componentes alterados

## 4. Verificação na pipeline

- [x] 4.1 Abrir o PR para `develop` e conferir na execução que o `smoke-test` roda depois dos sete jobs de imagem e passa, e que o `ci-ok` passa. Feito no #15 ([execução 46525186520](https://github.com/arturkcorr3a/EventFlow/actions/runs/46525186520)): build das imagens em 33 s com o cache do estágio 5, subida em 3 min 42 s, 67 verificações do script passando
- [x] 4.2 Abrir um PR de teste a partir desta branch com um healthcheck quebrado no `docker-compose.yml` e conferir que o `smoke-test` e o `ci-ok` falham e que o artefato `compose-logs` existe; fechar o PR sem merge e apagar a branch. Feito no #16 ([execução 46525216891](https://github.com/arturkcorr3a/EventFlow/actions/runs/46525216891)): Redis `unhealthy`, `smoke-test` e `ci-ok` falharam, publicação pulada e artefato `compose-logs` com `ps.txt` e `logs.txt`
- [x] 4.3 Corrigir a falha intermitente do `scripts/check-environment.sh` no runner: duas de quatro execuções do #15 reprovaram no preflight de CORS com `curl: (23) client returned ERROR on write of 65 bytes`, porque o `grep -q` saía antes de o `curl` terminar de escrever os cabeçalhos e o `pipefail` reprovava a verificação; as consultas HTTP passam a ler a resposta inteira antes do `grep` (`response_contains`), e o preflight mostra a resposta quando falha; verificar com o script passando localmente, a shellcheck sem avisos novos e a execução do PR

## 5. Documentação

- [x] 5.1 Atualizar `docs/pipeline-desenvolvimento.md`: estágio 6 sem a marca de pendente na tabela da seção 3, linha do `smoke-test` na seção 3.2 e ordem entre estágios, comentário do `ci.yml` na árvore da seção 5, estado atual da seção 6 (workflows, `docker-compose.yml` e o `ci-ok` já exigido nos rulesets `Main Protection` e `Develop Protection`); verificar que o texto não promete o `--full` na pipeline

## Depois do merge

- Conferir no push em `develop` que o `publish` roda depois do `smoke-test`.
- Abrir um PR só de documentação (o `smoke-test` não roda, o `ci-ok` passa) e um PR só com mudança no `docker-compose.yml` (só o `smoke-test` roda), fechando os dois sem merge.
