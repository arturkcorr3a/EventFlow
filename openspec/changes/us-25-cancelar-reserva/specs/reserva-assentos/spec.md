# Spec Delta

## ADDED Requirements

### Requirement: Cancelamento pelo dono
O Inventário DEVE (MUST) expor `POST /api/inventario/reservas/{id}/cancelamento`, com o qual o dono de uma reserva `ATIVA` e ainda no prazo desiste dela. O cancelamento muda a reserva para `CANCELADA`, preenche `encerrada_em`, devolve os assentos a `LIVRE` e os lugares aos lotes, e grava `reservation.cancelled` na outbox, tudo numa única transação, e responde `200` com a reserva cancelada.

#### Scenario: Cliente desiste da reserva
- **QUANDO** o dono cancela uma reserva `ATIVA` de dois assentos e um lugar de pista
- **ENTÃO** o Inventário responde `200` com `estado` `CANCELADA` e `encerradaEm` preenchido
- **E** os dois assentos voltam a `LIVRE` e o lote volta à quantidade disponível anterior
- **E** outro cliente consegue reservar os mesmos assentos

#### Scenario: reservation.cancelled publicado
- **QUANDO** uma reserva é cancelada e o Kafka está disponível
- **ENTÃO** o tópico `inventario.reservas` recebe uma mensagem com chave igual ao id da reserva, `eventType` `reservation.cancelled` e `payload.estado` `CANCELADA`

### Requirement: Só o dono cancela, e só reservas em aberto
O Inventário DEVE (MUST) responder `403` ao cancelamento pedido por outro usuário, `404` para reserva inexistente e `409` para reserva que não está `ATIVA` (paga, expirada ou já cancelada) ou cujo `expira_em` já passou. Nesses casos nada muda.

#### Scenario: Outro usuário tenta cancelar
- **QUANDO** um usuário diferente do dono pede o cancelamento
- **ENTÃO** o Inventário responde `403` e a reserva continua `ATIVA`

#### Scenario: Reserva paga
- **QUANDO** o dono pede o cancelamento de uma reserva `CONFIRMADA`
- **ENTÃO** o Inventário responde `409` e os assentos continuam como estavam

#### Scenario: Reserva já expirada
- **QUANDO** o dono pede o cancelamento de uma reserva `EXPIRADA`
- **ENTÃO** o Inventário responde `409`

#### Scenario: Cancelamento repetido
- **QUANDO** o dono pede o cancelamento de uma reserva já `CANCELADA`
- **ENTÃO** o Inventário responde `409` e nenhum evento novo é gravado
