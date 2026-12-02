# Tasks

## 1. Checkout: motivo de cancelamento (pedido-estados)

- [x] 1.1 Acrescentar `RESERVA_CANCELADA` (`RESERVADO` ou `AGUARDANDO` → `EXPIRADO`) em `domain/MotivoTransicao` e atualizar `PedidoTest` e `EstadoPedidoTest`; verificar com `./mvnw test` no Checkout

## 2. Checkout: consumo idempotente de `inventario.reservas`

- [x] 2.1 Criar `V5__evento_processado.sql`, a porta `EventoProcessadoRepository` e o adaptador JDBC; atualizar o `BaseServiceIT` para `"1:true", "2:true", "3:true", "5:true"`
- [x] 2.2 Acrescentar `PedidoRepository.findIdByReservaId` e a implementação em `JdbcPedidoRepository`
- [x] 2.3 Criar `EncerramentoReservaService` (registra o `eventId`, acha o pedido pela reserva e chama `PedidoService.transicionar`) com teste unitário cobrindo efeito, repetição e reserva sem pedido
- [x] 2.4 Criar `messaging/EnvelopeParser`, `MensagemInvalidaException`, `KafkaConsumerConfig` (backoff 1 s / 2 s / 4 s, DLT na mesma partição) e `ReservaKafkaConsumer` (expired → `RESERVA_EXPIRADA`, cancelled → `RESERVA_CANCELADA`, demais ignorados), com testes unitários do parser e do listener
- [x] 2.5 Configurar `spring.kafka.consumer`/`listener` e o bloco de topo `consumer.retry` no `application.yaml`; desligar os listeners por padrão nos testes (`src/test/resources/application.properties`)
- [x] 2.6 Criar `ConsistenciaPedidoIT` (PostgreSQL e Kafka reais; pedidos criados por HTTP com `Idempotency-Key`) cobrindo os cenários do Checkout em `consistencia-pedido` e o cancelamento de `pedido-estados`; verificar com `./mvnw verify` no Checkout
- [x] 2.7 Acrescentar a seção "Consumidores" no fim de `services/checkout/README.md`

## 3. Inventário: consumo idempotente de `checkout.pedidos`

- [x] 3.1 Criar `V8__evento_processado.sql`, a porta `EventoProcessadoRepository` e o adaptador JDBC; atualizar o `BaseServiceIT` para incluir `"8:true"`
- [x] 3.2 Acrescentar `ReservaRepository.confirm` (só de `ATIVA` para `CONFIRMADA`) e a implementação em `JdbcReservaRepository`
- [x] 3.3 Criar `ConfirmacaoPagamentoService` (registro do `eventId`, confirmação com assentos `VENDIDO`, conflito com `WARN` e contador `eventflow.reserva.pagamento.conflito` depois do commit) com teste unitário cobrindo confirmação, repetição, conflitos e reserva já confirmada
- [x] 3.4 Criar `messaging/EnvelopeParser`, `MensagemInvalidaException`, `KafkaConsumerConfig` e `PedidoKafkaConsumer` (`order.paid`, demais ignorados), com testes unitários do parser e do listener
- [x] 3.5 Configurar `spring.kafka.consumer`/`listener` e o bloco `consumer.retry` no `application.yaml`; desligar os listeners por padrão nos testes e ligá-los no `IntegrationTestSupport`, criando os tópicos `checkout.pedidos` e `checkout.pedidos.DLT`
- [x] 3.6 Criar `ConfirmacaoPagamentoIT` cobrindo os cenários do Inventário em `consistencia-pedido` (confirmação, conflitos, idempotência, falha transitória e mensagem inválida na DLT); verificar com `./mvnw verify` no Inventário
- [x] 3.7 Acrescentar a seção "Confirmação do pagamento (US-32)" em `services/inventario/README.md`

## 4. Documentação de planejamento

- [x] 4.1 Atualizar `docs/modelo-dados-conceitual.md`: §6.1 (motivo `RESERVA_CANCELADA`), §9.2, §12 (pendências 1 e 2 decididas) e §13 (linhas "Tabelas técnicas" e "Decisões da seção 12")
- [x] 4.2 Atualizar `docs/estrutura-mensageria-kafka.md`: §5.3 (motivo), §6.2 (conflito concluído sem DLT) e §9 (consumidores do Checkout e do Inventário)

## 5. Verificação integrada

- [x] 5.1 Rodar `./mvnw verify` em `services/checkout` e `services/inventario` e `openspec validate consistencia-pedido pedido-estados --type spec --strict` depois do arquivamento (antes dele, `openspec validate us-32-consistencia-reserva-pedido --strict`)

## Workflow follow-up

- Arquivar a mudança com `/opsx:archive` na própria branch, como último commit antes do PR.
- Abrir o PR para `develop` e acompanhar o `ci-ok`.
