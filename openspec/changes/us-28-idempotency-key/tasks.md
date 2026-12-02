# Tasks

## 1. Banco e persistência

- [x] 1.1 Criar `V4__chave_idempotencia.sql` (tabela `chave_idempotencia` da §9.3, chave `(cliente_id, operacao, chave)`, `CHECK` de `estado` e `operacao`, índice em `expira_em`) e atualizar o `BaseServiceIT` para `containsExactly("1:true", "2:true", "3:true", "4:true")`; verificar com `BaseServiceIT`
- [x] 1.2 Criar a porta `IdempotencyKeyRepository` e o `JdbcIdempotencyKeyRepository` (inserir se ausente, ler, retomar, concluir e liberar pela marca `criada_em`, apagar vencidas); verificado pelos cenários de integração do grupo 3

## 2. Componente de idempotência (aplicação, configuração e worker)

- [x] 2.1 Criar `IdempotencyOperation`, `IdempotencyKey` (validação de 1 a 255 caracteres), `IdempotencyKeyException`, `StoredResponse`, `IdempotentCompletion` e `IdempotencyService` (`claim` em `REQUIRES_NEW`, `complete` em `MANDATORY`, `release`, `purgeExpired`), com a tabela de decisão do design D4; verificar com `IdempotencyServiceTest` e `IdempotencyKeyTest`
- [x] 2.2 Criar `IdempotencyProperties` (`eventflow.idempotencia.ttl`, `processing-timeout`, `cleanup-interval-ms`) e o bloco no fim de `eventflow:` do `application.yaml`; verificar que o contexto sobe nos ITs
- [x] 2.3 Criar o worker `IdempotencyKeyCleanup` (agendado, falha só registrada em log); verificar com teste unitário do worker

## 3. Rota de criação de pedido

- [x] 3.1 Criar `api/IdempotentRequests` (cabeçalho, hash canônico, reserva, repetição com `Idempotent-Replayed: true` e `Location`, liberação na falha) e mapear `IdempotencyKeyException` no `ApiExceptionHandler` com os códigos do simulador; verificar com os cenários de integração
- [x] 3.2 Aplicar em `PedidoController.criar` e fazer `PedidoService.criar` concluir a chave dentro da sua transação (sobrecarga com `IdempotentCompletion`); verificar com teste unitário em `PedidoServiceIdempotencyTest`
- [x] 3.3 Fazer o `PedidoIT` enviar `Idempotency-Key` em toda criação e acrescentar um teste por cenário da spec `idempotencia-checkout` (sem chave, chave em branco, longa demais, primeira requisição, clientes diferentes, outra operação, clique duplo, resposta original após mudança, outra formatação, outra reserva, corpo diferente em processamento, requisição durante a execução, disparo simultâneo, nova tentativa após `503`, erro de negócio, conclusão perdida, retomada após limite, reutilização após 24 h, limpeza); verificar com `./mvnw verify`

## 4. Documentação e verificação final

- [x] 4.1 Acrescentar a seção "Idempotência" no README do Checkout logo após "Pedido" (contrato, códigos, curls, decisões e como a US-30 aplica o componente) e remover a frase de que a rota ainda não exige a chave; conferir os links
- [x] 4.2 Atualizar `docs/modelo-dados-conceitual.md`: §9.3 (falha libera, retomada após limite, o que é gravado) e linha nova `CHAVE_IDEMPOTENCIA` na §13 logo após `PEDIDO, ITEM_PEDIDO e HISTORICO_PEDIDO`
- [x] 4.3 Rodar `./mvnw verify` em `services/checkout` (Spotless, Checkstyle, unitários, ITs, JaCoCo) e `openspec validate us-28-idempotency-key --strict`; tudo verde

## Workflow follow-up

- Arquivar a mudança com `opsx:archive` na própria branch, como último commit antes do PR, e validar `openspec validate idempotencia-checkout --type spec --strict`.
- Abrir o PR para `develop` e acompanhar o `ci-ok`.
