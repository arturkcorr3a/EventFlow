# Spec Delta

## MODIFIED Requirements

### Requirement: Transições permitidas
O Checkout DEVE (MUST) mudar o estado de um pedido só por um motivo de transição, que define o destino, e só a partir das origens permitidas: `RESERVA_CONFIRMADA` (`CRIADO`→`RESERVADO`), `PAGAMENTO_INICIADO` (`RESERVADO`→`AGUARDANDO`), `PAGAMENTO_APROVADO` (`AGUARDANDO`→`PAGO`), `RESERVA_EXPIRADA` (`RESERVADO` ou `AGUARDANDO`→`EXPIRADO`), `RESERVA_CANCELADA` (`RESERVADO` ou `AGUARDANDO`→`EXPIRADO`), `PAGAMENTO_RECUSADO` (`AGUARDANDO`→`RESERVADO`) e `PAGAMENTO_FALHOU` (`AGUARDANDO`→`RESERVADO`).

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

#### Scenario: Falha do gateway dentro do prazo
- **QUANDO** o motivo `PAGAMENTO_FALHOU` é aplicado a um pedido `AGUARDANDO` antes de `expiraEm`
- **ENTÃO** o pedido volta a `RESERVADO`
- **E** a outbox ganha uma mensagem `order.status-changed` com `motivo` `PAGAMENTO_FALHOU`

### Requirement: Recusa de pagamento só dentro do prazo
O Checkout DEVE (MUST) rejeitar a volta de `AGUARDANDO` para `RESERVADO` por pagamento recusado (`PAGAMENTO_RECUSADO`) ou por falha do gateway (`PAGAMENTO_FALHOU`) quando o instante da transição for igual ou posterior a `expiraEm` do pedido; o pedido continua `AGUARDANDO` até a expiração.

#### Scenario: Recusa depois do prazo
- **QUANDO** o motivo `PAGAMENTO_RECUSADO` é aplicado a um pedido `AGUARDANDO` em um instante igual ou posterior a `expiraEm`
- **ENTÃO** a transição é rejeitada e o pedido continua `AGUARDANDO`

#### Scenario: Falha depois do prazo
- **QUANDO** o motivo `PAGAMENTO_FALHOU` é aplicado a um pedido `AGUARDANDO` em um instante igual ou posterior a `expiraEm`
- **ENTÃO** a transição é rejeitada e o pedido continua `AGUARDANDO`

## ADDED Requirements

### Requirement: Aprovação só até a margem de confirmação
O Checkout DEVE (MUST) rejeitar `PAGAMENTO_APROVADO` aplicado a um pedido `AGUARDANDO` quando o instante for posterior a `expiraEm` menos a margem de confirmação (10 s por padrão no fluxo de pagamento; zero quando nenhuma margem é informada), gravando a rejeição no histórico com `aceita = false`; o pedido continua `AGUARDANDO`.

#### Scenario: Aprovação dentro da margem
- **QUANDO** `PAGAMENTO_APROVADO` é aplicado com margem de 10 s a um pedido `AGUARDANDO` exatamente 10 s antes de `expiraEm`
- **ENTÃO** o pedido passa a `PAGO`

#### Scenario: Aprovação depois da margem
- **QUANDO** `PAGAMENTO_APROVADO` é aplicado com margem de 10 s a um pedido `AGUARDANDO` 9 s antes de `expiraEm`
- **ENTÃO** a transição é rejeitada, gravada com `aceita = false`, e o pedido continua `AGUARDANDO`

#### Scenario: Aprovação depois do prazo sem margem
- **QUANDO** `PAGAMENTO_APROVADO` é aplicado sem margem a um pedido `AGUARDANDO` depois de `expiraEm`
- **ENTÃO** a transição é rejeitada e o pedido continua `AGUARDANDO`
