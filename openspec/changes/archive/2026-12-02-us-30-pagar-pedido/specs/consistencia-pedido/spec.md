# Spec Delta

## MODIFIED Requirements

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
