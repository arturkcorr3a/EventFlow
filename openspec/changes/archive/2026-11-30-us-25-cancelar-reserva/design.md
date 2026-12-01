# Design

## Context

Motivação e escopo em `proposal.md`; requisitos nos deltas de `specs/reserva-assentos` e `specs/spa-base`.

A US-24 deixou pronta a `LiberacaoReserva`, que, dentro da transação de quem a chama, devolve os assentos a `LIVRE`, os lugares aos lotes, encerra a reserva com um estado final e grava o evento na outbox, com a ordem de locks reserva → assentos → lotes. Deixou também `Reserva.confirm` e `ReservaEncerradaException` para estados finais e prazo vencido, e a página `/reservas/:reservaId` na SPA.

## Goals / Non-Goals

**Goals:**

- Cancelamento tudo ou nada, com o mesmo evento e a mesma devolução da expiração.
- Nenhuma corrida entre cancelamento e expiração deixa assentos presos ou devolvidos duas vezes.

**Non-Goals:**

- Cancelar compras pagas ou estornar pagamentos.
- Atualizar o pedido do Checkout (US-32).

## Decisions

### D1. Rota `POST …/cancelamento`

`POST /api/inventario/reservas/{id}/cancelamento` em vez de `DELETE /api/inventario/reservas/{id}`: a reserva continua existindo (e consultável) depois do cancelamento, só muda de estado, e o `POST` num sub-recurso deixa isso explícito. A resposta é `200` com a reserva, no mesmo formato do `GET`.

### D2. Trava da reserva antes da checagem

O caso de uso trava a reserva com `SELECT … FOR UPDATE` (`ReservaRepository.lockById`) antes de conferir dono e estado. Se o worker de expiração já a travou (ele usa `SKIP LOCKED`, mas segura a trava até o fim da transação), o cancelamento espera e, ao ler, encontra `EXPIRADA` e responde `409`. Se o cancelamento trava primeiro, o worker pula a reserva, que já estará `CANCELADA` na próxima varredura. A devolução, portanto, acontece uma única vez.

### D3. Guardas no domínio

`Reserva.cancel(agora)` exige `ATIVA` e `agora < expiraEm`, como `confirm`, e devolve a reserva `CANCELADA` com `encerradaEm = agora`. Uma reserva `CONFIRMADA` (paga) falha na guarda, o que atende "reservas já pagas não são canceláveis por esta rota". A exceção `ReservaEncerradaException` vira `409` `RESERVA_ENCERRADA` no `ApiExceptionHandler`, no corpo `ErroResponse` da US-18.

### D4. Botão na página da reserva

O cartão fala em "botão de desistir no checkout". O checkout é do E5 e ainda não existe; a página de reserva da US-24 é hoje a tela em que o cliente acompanha o prazo antes de pagar, então o botão fica nela. Quando o checkout existir, ele pode reaproveitar a mesma chamada.

### D5. Estratégia de testes por cenário

| Cenários | Teste |
|---|---|
| `cancel` e estados finais | `ReservaTest` |
| Orquestração: trava, dono, guarda e devolução | `CancelamentoReservaServiceTest` (Mockito) |
| Contrato HTTP (`200`, `403`, `404`, `409`) | `ReservaControllerTest` |
| Devolução, evento na outbox e no Kafka, assentos reserváveis de novo, outro usuário, reserva paga, expirada e repetida | `CancelamentoReservaIT` |
| Botão e mensagens | `ReservaPage.test.tsx` |

## Risks / Trade-offs

- **Reserva paga:** só fica `CONFIRMADA` quando o consumidor de `order.paid` existir (US-32). Até lá, o teste do cenário "Reserva paga" prepara o estado direto no banco.
