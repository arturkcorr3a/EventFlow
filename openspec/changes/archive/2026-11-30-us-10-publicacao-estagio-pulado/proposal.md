# Proposal

## Why

O push do merge do #21 em `develop` ([execução 46536470142](https://github.com/arturkcorr3a/EventFlow/actions/runs/46536470142)) passou em todos os estágios, inclusive no smoke test, mas não publicou a imagem `eventflow-frontend`. O job `publish` não usa uma função de status na condição, então o GitHub aplica o `success()` implícito, que considera todos os jobs da cadeia de dependências, não só os `needs` diretos. Num push que altera só a SPA (ou só o gateway), `integration-tests` e `coverage-report` são pulados por falta de mudança, e esse pulo indireto pula o `publish`.

O problema existe desde a US-10 ([cartão no Trello](https://trello.com/c/TLxeOVhI)) e não apareceu antes porque os pushes anteriores em `develop` alteraram serviços de domínio. Ele contraria o requisito "Publicação das imagens após o merge", que pede a imagem de cada componente alterado.

## What Changes

- Condição do job `publish` no `ci.yml` com `always()` e o resultado explícito do `smoke-test` (`success`), mantendo a exigência de push em `develop` e de componentes alterados.
- Cenário novo na spec `pipeline-ci`: merge só da SPA publica a imagem `eventflow-frontend`.

## Capabilities

### New Capabilities

Nenhuma.

### Modified Capabilities

- `pipeline-ci`: o requisito "Publicação das imagens após o merge" passa a dizer que estágios pulados por falta de mudança não impedem a publicação, com o cenário do merge só da SPA.

## Impact

- **Código:** `.github/workflows/ci.yml` (job `publish`).
- **Verificação:** só é possível num push em `develop` que altere a SPA ou o gateway sem alterar serviços de domínio; este PR altera a pipeline e seleciona todos os componentes.
