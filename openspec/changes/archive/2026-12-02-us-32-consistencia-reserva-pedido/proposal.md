# Proposal

## Why

A US-32 (Consistência entre reserva, pedido e pagamento) fecha o laço assíncrono entre o Inventário e o Checkout: como Cliente, quero que o pedido reflita corretamente a expiração ou o cancelamento da reserva, para que o estado da compra seja sempre o mesmo em todos os serviços. Hoje a máquina de estados do pedido (US-27) já tem o motivo `RESERVA_EXPIRADA`, e as duas outboxes (US-24, US-25, US-27 e US-31) já publicam `reservation.expired`, `reservation.cancelled` e `order.paid`, mas nenhum desses eventos é consumido: um pedido continua `RESERVADO` depois que a reserva expira, e um pagamento aprovado não marca os assentos como `VENDIDO`.

Critérios de aceitação da história:

1. Ao consumir `reservation.expired`, o pedido passa a Expirado.
2. Uma confirmação de pagamento para pedido já Expirado é rejeitada pela máquina de estados e registrada.
3. Os consumidores são idempotentes: a mesma mensagem processada duas vezes tem um único efeito.

Decisões de produto tomadas pelo usuário para esta história (pendências 1 e 2 da seção 12 do modelo de dados):

- **Cancelamento:** `reservation.cancelled` leva o pedido a `EXPIRADO`, com o motivo novo `RESERVA_CANCELADA` (no histórico e no `order.status-changed`). Não há estado `CANCELADO`; a máquina continua com os cinco estados.
- **Corrida pagamento × expiração:** a US-32 só **detecta**. O Inventário só confirma a reserva e marca os assentos `VENDIDO` se a reserva estiver `ATIVA`; se ela já expirou ou foi cancelada, não vende de novo, registra o conflito (log `WARN` e métrica) e conclui a mensagem, sem retentativa infinita. A compensação (estorno, ou confirmar a reserva antes de cobrar) fica para a US-30.

## What Changes

- **Checkout — consumidor de `inventario.reservas`** (grupo `checkout`): `reservation.expired` aplica `RESERVA_EXPIRADA` e `reservation.cancelled` aplica `RESERVA_CANCELADA` ao pedido da reserva, pelo caso de uso de transição da US-27. `reservation.created` é ignorado. Uma reserva sem pedido (o caso comum: o cliente reservou e não seguiu para o checkout) conclui a mensagem sem efeito. Uma reserva cujo pedido já está `PAGO` gera transição rejeitada, gravada no histórico com `aceita = false` (detecção da corrida do lado do Checkout).
- **Checkout — domínio:** motivo novo `RESERVA_CANCELADA` (`RESERVADO` ou `AGUARDANDO` → `EXPIRADO`).
- **Inventário — consumidor de `checkout.pedidos`** (grupo `inventario`): `order.paid` confirma a reserva (`ATIVA` → `CONFIRMADA`) e marca os assentos `RESERVADO` → `VENDIDO`, na mesma transação. Se a reserva não estiver aberta (`EXPIRADA`, `CANCELADA`, vencida ou inexistente), registra o conflito com log `WARN` e a métrica `eventflow_reserva_pagamento_conflito_total` e conclui a mensagem. `order.status-changed` é ignorado.
- **Idempotência nos dois serviços:** tabela `evento_processado` (seção 9.2 do modelo de dados) gravada na mesma transação do efeito; migrações `V5__evento_processado.sql` (Checkout) e `V8__evento_processado.sql` (Inventário).
- **Confiabilidade dos consumidores** no padrão da Telemetria (US-41): confirmação manual do offset por mensagem, retentativa com *backoff* exponencial 1 s / 2 s / 4 s e envio a `<tópico>.DLT` na mesma partição; mensagem inválida vai direto à DLT.
- **Documentação:** modelo de dados (§6.1 motivo novo, §9.2, §12 com as duas decisões, §13), estrutura de mensageria (§5.3, §9) e READMEs dos dois serviços.

Fora do escopo: a compensação da corrida (estorno ou confirmação antes da cobrança, US-30); rota de pagamento e webhook (US-30); `Idempotency-Key` (US-28); publicação de um evento de reserva confirmada (não existe no contrato de mensageria).

## Capabilities

### New Capabilities

- `consistencia-pedido`: consumo idempotente dos eventos de reserva pelo Checkout e de `order.paid` pelo Inventário, que mantém pedido, reserva e assentos coerentes entre os serviços, com retentativa, DLT e detecção da corrida entre pagamento e expiração.

### Modified Capabilities

- `pedido-estados`: o motivo `RESERVA_CANCELADA` entra nas transições permitidas (`RESERVADO` ou `AGUARDANDO` → `EXPIRADO`) e no evento `order.status-changed`.

## Impact

- **Checkout:** `domain/MotivoTransicao`; caso de uso novo de encerramento de reserva em `application` (chama `PedidoService.transicionar`, sem mexer em `PedidoService.criar`); `PedidoRepository`/`JdbcPedidoRepository` ganham a busca do pedido pela reserva; porta e adaptador de `evento_processado`; pacote `messaging` ganha o consumidor, o parser do envelope e a configuração de retentativa e DLT; `application.yaml` (`spring.kafka.consumer`/`listener` e bloco de topo `consumer:` com a retentativa); `V5__evento_processado.sql`; `BaseServiceIT` passa a esperar a V5.
- **Inventário:** `Reserva.confirm` já existe; caso de uso novo de confirmação de pagamento; `ReservaRepository` ganha a gravação da confirmação; porta e adaptador de `evento_processado`; consumidor, parser e configuração no pacote `messaging`; `application.yaml`; `V8__evento_processado.sql`; `BaseServiceIT` passa a esperar a V8.
- **Kafka:** nenhum tópico novo; `inventario.reservas`, `checkout.pedidos` e suas DLTs já são criados por `infra/kafka/create-topics.sh`.
- **Testes:** ITs novos com PostgreSQL e Kafka reais nos dois serviços; os ITs existentes (`PedidoIT`, `AuthorizationIT` etc.) não mudam e ficam com os consumidores desligados por padrão nos testes.
- **Outras histórias:** US-28 edita em paralelo o `BaseServiceIT` do Checkout (conflito trivial previsto: a lista final é V1 a V5); US-30 herda a detecção da corrida e implementa a compensação.
