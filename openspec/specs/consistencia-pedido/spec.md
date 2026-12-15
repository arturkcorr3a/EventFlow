# consistencia-pedido Specification

## Purpose
Mantém pedido, reserva e assentos coerentes entre o Checkout e o Inventário: o Checkout consome os eventos de encerramento da reserva e o Inventário consome o pagamento do pedido, de forma idempotente, com retentativa, DLT e detecção da corrida entre pagamento e expiração.

## Requirements

### Requirement: Pedido expira com a reserva
O Checkout DEVE (MUST) consumir `reservation.expired` do tópico `inventario.reservas`, no grupo de consumo `checkout`, e aplicar o motivo `RESERVA_EXPIRADA` ao pedido da reserva informada em `payload.reservaId`, pelo mesmo caminho de qualquer transição do pedido: histórico e outbox na mesma transação.

#### Scenario: Reserva expirada com o pedido reservado
- **QUANDO** o Checkout consome `reservation.expired` de uma reserva cujo pedido está `RESERVADO`
- **ENTÃO** o pedido passa a `EXPIRADO`
- **E** `historico_pedido` ganha a linha `RESERVADO`→`EXPIRADO` aceita com motivo `RESERVA_EXPIRADA`
- **E** a outbox ganha uma mensagem `order.status-changed` com `estadoDestino` `EXPIRADO` e `motivo` `RESERVA_EXPIRADA`

#### Scenario: Reserva expirada com o pagamento em andamento
- **QUANDO** o Checkout consome `reservation.expired` de uma reserva cujo pedido está `AGUARDANDO`
- **ENTÃO** o pedido passa a `EXPIRADO`

### Requirement: Cancelamento da reserva expira o pedido
O Checkout DEVE (MUST) consumir `reservation.cancelled` do tópico `inventario.reservas` e aplicar ao pedido da reserva o motivo `RESERVA_CANCELADA`, que o leva a `EXPIRADO`. Não existe estado `CANCELADO`: o motivo distingue o cancelamento da expiração no histórico e no evento.

#### Scenario: Cliente cancela a reserva que tem pedido
- **QUANDO** o Checkout consome `reservation.cancelled` de uma reserva cujo pedido está `RESERVADO`
- **ENTÃO** o pedido passa a `EXPIRADO`
- **E** `historico_pedido` ganha a linha `RESERVADO`→`EXPIRADO` aceita com motivo `RESERVA_CANCELADA`
- **E** a outbox ganha uma mensagem `order.status-changed` com `estadoDestino` `EXPIRADO` e `motivo` `RESERVA_CANCELADA`

### Requirement: Reserva sem pedido
O Checkout DEVE (MUST) concluir sem efeito e sem erro um `reservation.expired` ou `reservation.cancelled` de uma reserva que não tem pedido, registrando a mensagem como processada, de modo que o consumo da partição siga normalmente.

#### Scenario: Reserva expirada sem pedido
- **QUANDO** o Checkout consome `reservation.expired` de uma reserva para a qual nenhum pedido foi criado
- **ENTÃO** nenhum pedido muda, nada é gravado no histórico nem na outbox e a mensagem é registrada como processada
- **E** a próxima mensagem da mesma partição é consumida normalmente

### Requirement: Tipos de evento não tratados
O Checkout DEVE (MUST) ignorar, sem gravar nada e sem erro, os tipos de `inventario.reservas` que não trata, como `reservation.created`. O Inventário DEVE ignorar da mesma forma os tipos de `checkout.pedidos` que não trata, como `order.status-changed`.

#### Scenario: Reserva criada
- **QUANDO** o Checkout consome `reservation.created`
- **ENTÃO** nenhum pedido muda e nada é registrado como processado

#### Scenario: Mudança de estado do pedido
- **QUANDO** o Inventário consome `order.status-changed`
- **ENTÃO** nenhuma reserva nem assento muda e nada é registrado como processado

### Requirement: Pagamento depois da expiração é rejeitado
O Checkout DEVE (MUST) rejeitar e registrar, pela máquina de estados, a confirmação de pagamento de um pedido que o consumo de `reservation.expired` ou `reservation.cancelled` já levou a `EXPIRADO`, e DEVE rejeitar e registrar o encerramento da reserva quando o pedido já está `PAGO`.

#### Scenario: Aprovação depois do consumo da expiração
- **QUANDO** um pedido levado a `EXPIRADO` pelo consumo de `reservation.expired` recebe o motivo `PAGAMENTO_APROVADO`
- **ENTÃO** a transição é rejeitada e o pedido continua `EXPIRADO`
- **E** `historico_pedido` ganha a linha `EXPIRADO`→`PAGO` com `aceita = false` e uma linha de log de aviso é escrita
- **E** nenhuma mensagem nova é gravada na outbox

#### Scenario: Expiração chega depois do pagamento
- **QUANDO** o Checkout consome `reservation.expired` de uma reserva cujo pedido já está `PAGO`
- **ENTÃO** a transição é rejeitada e o pedido continua `PAGO`
- **E** `historico_pedido` ganha a linha `PAGO`→`EXPIRADO` com `aceita = false` e motivo `RESERVA_EXPIRADA`

### Requirement: Consumo idempotente no Checkout
O Checkout DEVE (MUST) gravar o `eventId` de cada mensagem tratada de `inventario.reservas` em `evento_processado` (consumidor `checkout`), na mesma transação do efeito, e descartar sem efeito uma mensagem cujo `eventId` já foi processado.

#### Scenario: Mesma expiração consumida duas vezes
- **QUANDO** a mesma mensagem `reservation.expired` (mesmo `eventId`) é consumida duas vezes
- **ENTÃO** o pedido tem uma única linha de histórico com motivo `RESERVA_EXPIRADA` e a outbox uma única mensagem dessa transição
- **E** `evento_processado` tem uma única linha para esse `eventId`

### Requirement: Pagamento confirma a reserva
O Inventário DEVE (MUST) consumir `order.paid` do tópico `checkout.pedidos`, no grupo de consumo `inventario`, e, se a reserva de `payload.reservaId` estiver `ATIVA` e o `payload.pagoEm` for anterior a `expiraEm` da reserva, levá-la a `CONFIRMADA` e seus assentos de `RESERVADO` a `VENDIDO`, na mesma transação. O prazo é julgado pelo instante do pagamento, não pelo do consumo. A quantidade disponível dos lotes não muda.

#### Scenario: Pagamento de uma reserva ativa
- **QUANDO** o Inventário consome `order.paid` de uma reserva `ATIVA` e no prazo, com um assento numerado e um lugar de pista
- **ENTÃO** a reserva passa a `CONFIRMADA`
- **E** o assento passa a `VENDIDO`
- **E** a quantidade disponível dos lotes continua a mesma de depois da reserva

#### Scenario: Reserva confirmada não expira
- **QUANDO** uma reserva foi confirmada pelo consumo de `order.paid` e o prazo dela passa
- **ENTÃO** a reserva continua `CONFIRMADA` e o assento continua `VENDIDO`

#### Scenario: Pago no prazo e consumido depois do prazo
- **QUANDO** o Inventário consome, depois de `expiraEm`, o `order.paid` de uma reserva ainda `ATIVA` cujo `pagoEm` é anterior a `expiraEm`
- **ENTÃO** a reserva passa a `CONFIRMADA` e o assento a `VENDIDO`
- **E** a métrica de conflito não aumenta

### Requirement: Conflito entre pagamento e reserva encerrada
O Inventário DEVE (MUST) não vender de novo quando `order.paid` chega para uma reserva que não está aberta no instante do pagamento (`EXPIRADA`, `CANCELADA`, ou `ATIVA` com `pagoEm` igual ou posterior a `expiraEm`, registrada como `ATIVA_VENCIDA`) ou que não existe: não muda reserva nem assentos, escreve log de aviso, incrementa a métrica `eventflow_reserva_pagamento_conflito_total` com o estado encontrado e conclui a mensagem, sem retentativa nem DLT.

#### Scenario: Pagamento de reserva expirada
- **QUANDO** o Inventário consome `order.paid` de uma reserva `EXPIRADA` cujo assento já voltou a `LIVRE`
- **ENTÃO** a reserva continua `EXPIRADA` e o assento continua `LIVRE`
- **E** uma linha de log de aviso cita o pedido e a reserva, e a métrica de conflito com estado `EXPIRADA` aumenta em 1
- **E** a mensagem é registrada como processada e não vai para a DLT

#### Scenario: Pagamento de reserva cancelada
- **QUANDO** o Inventário consome `order.paid` de uma reserva `CANCELADA`
- **ENTÃO** a reserva continua `CANCELADA` e a métrica de conflito com estado `CANCELADA` aumenta em 1

#### Scenario: Pagamento de reserva inexistente
- **QUANDO** o Inventário consome `order.paid` cujo `reservaId` não existe
- **ENTÃO** nada muda, a métrica de conflito com estado `NAO_ENCONTRADA` aumenta em 1 e a mensagem é registrada como processada

#### Scenario: Reserva já confirmada
- **QUANDO** o Inventário consome um `order.paid` com `eventId` novo para uma reserva que já está `CONFIRMADA`
- **ENTÃO** nada muda e a métrica de conflito não aumenta

#### Scenario: Pagamento feito depois do prazo
- **QUANDO** o Inventário consome o `order.paid` de uma reserva ainda `ATIVA` cujo `pagoEm` é posterior a `expiraEm`
- **ENTÃO** a reserva e o assento não mudam
- **E** a métrica de conflito com estado `ATIVA_VENCIDA` aumenta em 1

### Requirement: Consumo idempotente no Inventário
O Inventário DEVE (MUST) gravar o `eventId` de cada `order.paid` tratado em `evento_processado` (consumidor `inventario`), na mesma transação do efeito ou do registro do conflito, e descartar sem efeito uma mensagem cujo `eventId` já foi processado.

#### Scenario: Mesmo pagamento consumido duas vezes
- **QUANDO** a mesma mensagem `order.paid` (mesmo `eventId`) é consumida duas vezes
- **ENTÃO** a reserva é confirmada uma única vez e `evento_processado` tem uma única linha para esse `eventId`

#### Scenario: Conflito repetido conta uma vez
- **QUANDO** a mesma mensagem `order.paid` de uma reserva `EXPIRADA` é consumida duas vezes
- **ENTÃO** a métrica de conflito aumenta uma única vez

### Requirement: Retentativa e mensagens mortas
Os consumidores do Checkout e do Inventário DEVEM (MUST) confirmar o offset só depois da transação do efeito, retentar uma falha transitória 3 vezes com espera exponencial (1 s, 2 s e 4 s por padrão) e, esgotadas as tentativas, publicar a mensagem em `<tópico>.DLT` na mesma partição de origem e seguir para a próxima. Nada do efeito parcial fica gravado.

#### Scenario: Falha transitória no Checkout
- **QUANDO** o processamento de um `reservation.expired` falha em todas as tentativas
- **ENTÃO** a mensagem é tentada 4 vezes no total e publicada em `inventario.reservas.DLT` na mesma partição
- **E** o pedido não muda e o `eventId` não é registrado em `evento_processado`

#### Scenario: Falha transitória no Inventário
- **QUANDO** o processamento de um `order.paid` falha em todas as tentativas
- **ENTÃO** a mensagem é publicada em `checkout.pedidos.DLT` na mesma partição
- **E** a reserva continua `ATIVA` e o `eventId` não é registrado em `evento_processado`

### Requirement: Mensagem inválida vai direto à DLT
Os consumidores DEVEM (MUST) enviar direto a `<tópico>.DLT`, sem retentativa, a mensagem de um tipo tratado com JSON inválido, `schemaVersion` diferente de 1 ou sem os campos obrigatórios (`eventId`, `payload.reservaId` e, no `order.paid`, `payload.pedidoId` e `payload.pagoEm` em ISO 8601).

#### Scenario: JSON inválido no Checkout
- **QUANDO** o Checkout recebe em `inventario.reservas` uma mensagem que não é JSON válido
- **ENTÃO** a mensagem é publicada em `inventario.reservas.DLT` na mesma partição

#### Scenario: Pagamento sem reserva no Inventário
- **QUANDO** o Inventário recebe um `order.paid` sem `payload.reservaId`
- **ENTÃO** a mensagem é publicada em `checkout.pedidos.DLT` na mesma partição, sem retentativa

#### Scenario: Pagamento sem instante no Inventário
- **QUANDO** o Inventário recebe um `order.paid` sem `payload.pagoEm`
- **ENTÃO** a mensagem é publicada em `checkout.pedidos.DLT` na mesma partição, sem retentativa
