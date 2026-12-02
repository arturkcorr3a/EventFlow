# Proposal

## Why

A US-25 ([cartão no Trello](https://trello.com/c/YLCrDQeP)) pede que o Cliente possa desistir de uma reserva antes de pagar, para liberar os assentos imediatamente, sem esperar os 10 minutos da expiração (US-24).

Critérios de aceitação da história:

1. O cancelamento devolve os assentos atomicamente e publica `reservation.cancelled`.
2. Só o dono da reserva pode cancelá-la; reservas já pagas não são canceláveis por esta rota.

## What Changes

- **Rota `POST /api/inventario/reservas/{id}/cancelamento`** (exige JWT): o dono de uma reserva `ATIVA` e no prazo a cancela; resposta `200` com a reserva `CANCELADA`. `403` para outro usuário, `404` para reserva inexistente, `409` para reserva paga, expirada, já cancelada ou vencida.
- **Domínio:** `Reserva.cancel(agora)`, com as mesmas guardas de `confirm` (só `ATIVA` antes de `expira_em`).
- **Devolução:** reaproveita a `LiberacaoReserva` da US-24, que já devolve assentos e lotes e grava o evento na mesma transação; o evento passa a ser `reservation.cancelled`.
- **SPA:** botão "Desistir da reserva" na página `/reservas/:reservaId` da US-24.

Fora do escopo: estorno de reserva paga (não há rota de cancelamento de compra no backlog); reflexo do cancelamento no pedido (US-32 e decisão 2 do modelo de dados §12).

## Capabilities

### New Capabilities

Nenhuma.

### Modified Capabilities

- `reserva-assentos`: ganha os requisitos de cancelamento pelo dono e de recusa para reservas encerradas.
- `spa-base`: ganha o requisito "Desistir da reserva" na página da reserva.

## Impact

- **Inventário:** `ReservaRepository.lockById`, `CancelamentoReservaService` e a nova rota em `ReservaController`.
- **SPA:** `ReservaPage` e seus testes.
- **Kafka:** novo tipo `reservation.cancelled` em `inventario.reservas`, já previsto na estrutura de mensageria §5.2.
- **Documentos:** `services/inventario/README.md` e `docs/estrutura-mensageria-kafka.md` §9.
- **Outras histórias:** parte da branch da US-24 (`feat/US-24-expiracao-reserva`), que precisa ser integrada antes.
