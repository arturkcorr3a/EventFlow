# Tasks

Correção da US-10. Verificação de workflow com `docker run --rm -v "$PWD":/repo:Z -w /repo rhysd/actionlint:latest -no-color` sem erros.

## 1. Condição da publicação

- [x] 1.1 Trocar a condição do job `publish` por `always()`, push em `develop`, componentes alterados e `needs.smoke-test.result == 'success'`, com um comentário explicando o `success()` implícito; verificar com o actionlint e conferindo que uma falha em qualquer estágio ainda impede a publicação (o `smoke-test` só termina com `success` se o estágio 5 passou ou se só o ambiente mudou, e nesse caso a lista de componentes está vazia)

## 2. Verificação

- [x] 2.1 Abrir o PR e conferir na execução que o `ci-ok` passa e que o `publish` é pulado no PR. Feito na [execução 46537713107](https://github.com/arturkcorr3a/EventFlow/actions/runs/46537713107)

## Depois do merge

- No próximo push em `develop` que altere só a SPA ou só o gateway, conferir que o `publish` roda para o componente alterado.
