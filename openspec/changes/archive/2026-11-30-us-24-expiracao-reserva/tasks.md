# Tasks

Os grupos correspondem aos itens do checklist `Tasks` do cartão no Trello (US-24.1 a US-24.5), indicados entre parênteses. As decisões citadas (D1 a D6) estão em `design.md`.

## 1. Domínio

- [x] 1.1 `Reserva.expire`, `Reserva.confirm` e `ReservaEncerradaException` (D3), com testes unitários das transições e dos estados finais. Verificar com `./mvnw test` e cobertura do `domain` ≥ 70%

## 2. Devolução atômica (US-24.2)

- [x] 2.1 `EstoqueLoteRepository.giveBack` e `ReservaRepository.close` (condicional ao estado `ATIVA`)
- [x] 2.2 `LiberacaoReserva` na camada `application`, com a ordem de locks de D2, e teste unitário com Mockito

## 3. Agendador persistente (US-24.1)

- [x] 3.1 Migração `V7__reserva_ativa_expira_em.sql` com o índice parcial (D1) e `ReservaRepository.lockExpired` com `FOR UPDATE SKIP LOCKED`
- [x] 3.2 `ExpiracaoReservaService.expireDue` (D4) e `ReservaExpirationWorker` com `RESERVA_EXPIRATION_INTERVAL`

## 4. Evento (US-24.3)

- [x] 4.1 Gravar `reservation.expired` na outbox com o `payload` da reserva expirada

## 5. Testes com relógio controlado (US-24.4)

- [x] 5.1 `ExpiracaoReservaIT`: 9 min 59 s mantém `ATIVA`; 10 min expira, devolve assentos e lotes, grava e publica `reservation.expired`; assentos voltam a ser reserváveis
- [x] 5.2 `ExpiracaoReservaIT`: reinício do serviço durante o prazo, com banco próprio
- [x] 5.3 Atualizar `BaseServiceIT` com a versão 7 no histórico do Flyway

## 6. Contagem regressiva na SPA (US-24.5)

- [x] 6.1 Página `ReservaPage` em `/reservas/:reservaId` (D5) e testes Vitest dos cenários de "Contagem regressiva da reserva" e da rota. Verificar com `npm run lint && npm test && npm run build`

## 7. Documentação e verificação

- [x] 7.1 Atualizar `services/inventario/README.md`, `frontend/README.md` e `docs/estrutura-mensageria-kafka.md` §9
- [x] 7.2 Rodar `./mvnw -B spotless:check checkstyle:check verify` no Inventário e `openspec validate us-24-expiracao-reserva --strict`



## Registro da verificação

- `./mvnw -B clean spotless:check checkstyle:check verify` no Inventário, sobre a US-23 e o E3: 201 testes unitários e 118 de integração passando, entre eles os 5 do `ExpiracaoReservaIT` (prazo de 9 min 59 s e de 10 min com o `MutableClock`, publicação no Kafka, assentos reserváveis de novo, reinício e expiração única com duas instâncias). Cobertura de linhas do pacote `domain`: 99,1% (455 de 459).
- SPA: `npm run lint`, `npm test` (102 testes, 6 da `ReservaPage`) e `npm run build` passando.
