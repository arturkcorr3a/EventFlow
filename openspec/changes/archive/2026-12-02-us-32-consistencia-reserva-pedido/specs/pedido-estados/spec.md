# Spec Delta

## MODIFIED Requirements

### Requirement: Transições permitidas
O Checkout DEVE (MUST) mudar o estado de um pedido só por um motivo de transição, que define o destino, e só a partir das origens permitidas: `RESERVA_CONFIRMADA` (`CRIADO`→`RESERVADO`), `PAGAMENTO_INICIADO` (`RESERVADO`→`AGUARDANDO`), `PAGAMENTO_APROVADO` (`AGUARDANDO`→`PAGO`), `RESERVA_EXPIRADA` (`RESERVADO` ou `AGUARDANDO`→`EXPIRADO`), `RESERVA_CANCELADA` (`RESERVADO` ou `AGUARDANDO`→`EXPIRADO`) e `PAGAMENTO_RECUSADO` (`AGUARDANDO`→`RESERVADO`).

#### Scenario: Reserva confirmada
- **QUANDO** o motivo `RESERVA_CONFIRMADA` é aplicado a um pedido `CRIADO`
- **ENTÃO** o pedido passa a `RESERVADO`

#### Scenario: Pagamento iniciado
- **QUANDO** o motivo `PAGAMENTO_INICIADO` é aplicado a um pedido `RESERVADO`
- **ENTÃO** o pedido passa a `AGUARDANDO`

#### Scenario: Pagamento aprovado
- **QUANDO** o motivo `PAGAMENTO_APROVADO` é aplicado a um pedido `AGUARDANDO`
- **ENTÃO** o pedido passa a `PAGO`

#### Scenario: Prazo vencido com o pedido reservado
- **QUANDO** o motivo `RESERVA_EXPIRADA` é aplicado a um pedido `RESERVADO`
- **ENTÃO** o pedido passa a `EXPIRADO`

#### Scenario: Prazo vencido com o pagamento em andamento
- **QUANDO** o motivo `RESERVA_EXPIRADA` é aplicado a um pedido `AGUARDANDO`
- **ENTÃO** o pedido passa a `EXPIRADO`

#### Scenario: Reserva cancelada com o pedido reservado
- **QUANDO** o motivo `RESERVA_CANCELADA` é aplicado a um pedido `RESERVADO`
- **ENTÃO** o pedido passa a `EXPIRADO`

#### Scenario: Reserva cancelada com o pagamento em andamento
- **QUANDO** o motivo `RESERVA_CANCELADA` é aplicado a um pedido `AGUARDANDO`
- **ENTÃO** o pedido passa a `EXPIRADO`

#### Scenario: Pagamento recusado dentro do prazo
- **QUANDO** o motivo `PAGAMENTO_RECUSADO` é aplicado a um pedido `AGUARDANDO` antes de `expiraEm`
- **ENTÃO** o pedido volta a `RESERVADO`

### Requirement: Evento de mudança de estado na outbox
O Checkout DEVE (MUST) gravar na outbox, na mesma transação de cada transição aceita para destino diferente de `PAGO`, uma mensagem `order.status-changed` com agregado `PEDIDO`, o id do pedido como agregado e o payload da seção 5.3 da estrutura de mensageria: `pedidoId`, `reservaId`, `eventoId`, `clienteId`, `estadoOrigem`, `estadoDestino` e `motivo`.

#### Scenario: Recusa publica mudança de estado
- **QUANDO** um pagamento é recusado dentro do prazo
- **ENTÃO** a outbox ganha uma mensagem `order.status-changed` com `estadoOrigem` `AGUARDANDO`, `estadoDestino` `RESERVADO` e `motivo` `PAGAMENTO_RECUSADO`

#### Scenario: Expiração publica mudança de estado
- **QUANDO** um pedido `RESERVADO` expira
- **ENTÃO** a outbox ganha uma mensagem `order.status-changed` com `estadoDestino` `EXPIRADO` e `motivo` `RESERVA_EXPIRADA`

#### Scenario: Cancelamento da reserva publica mudança de estado
- **QUANDO** a reserva de um pedido `RESERVADO` é cancelada
- **ENTÃO** a outbox ganha uma mensagem `order.status-changed` com `estadoDestino` `EXPIRADO` e `motivo` `RESERVA_CANCELADA`
