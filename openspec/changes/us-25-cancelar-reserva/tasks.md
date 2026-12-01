# Tasks

Os grupos correspondem aos itens do checklist `Tasks` do cartão no Trello (US-25.1 a US-25.3), indicados entre parênteses. As decisões citadas (D1 a D5) estão em `design.md`.

## 1. Endpoint de cancelamento (US-25.1)

- [x] 1.1 `Reserva.cancel` (D3), com testes unitários
- [x] 1.2 `ReservaRepository.lockById` com `FOR UPDATE` (D2)
- [x] 1.3 `CancelamentoReservaService.cancel` com checagem de dono e de estado, e teste unitário com Mockito
- [x] 1.4 `POST /api/inventario/reservas/{id}/cancelamento` (D1) e `ReservaEncerradaException` → `409` no `ApiExceptionHandler`, com testes `@WebMvcTest`

## 2. Devolução atômica (US-25.2)

- [x] 2.1 Reaproveitar a `LiberacaoReserva` da US-24 com o estado `CANCELADA` e o evento `reservation.cancelled`
- [x] 2.2 `CancelamentoReservaIT` com os cenários de "Cancelamento pelo dono" e "Só o dono cancela, e só reservas em aberto"

## 3. Botão de desistir (US-25.3)

- [x] 3.1 Botão "Desistir da reserva" na `ReservaPage` (D4) e testes Vitest dos cenários de "Desistir da reserva". Verificar com `npm run lint && npm test && npm run build`

## 4. Documentação e verificação

- [x] 4.1 Atualizar `services/inventario/README.md` e `docs/estrutura-mensageria-kafka.md` §9
- [x] 4.2 Rodar `./mvnw -B spotless:check checkstyle:check verify` no Inventário e `openspec validate us-25-cancelar-reserva --strict`



## Registro da verificação

- `./mvnw -B clean spotless:check checkstyle:check verify` no Inventário, sobre as US-23 e US-24 e o E3: 212 testes unitários e 125 de integração passando, entre eles os 7 do `CancelamentoReservaIT`. Cobertura de linhas do pacote `domain`: 99,1% (458 de 462).
- SPA: `npm run lint`, `npm test` (106 testes, 10 da `ReservaPage`) e `npm run build` passando.
