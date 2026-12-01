# Tasks

Os grupos correspondem aos itens do checklist `Tasks` do cartão no Trello (US-24.1 a US-24.5), indicados entre parênteses. As decisões citadas (D1 a D6) estão em `design.md`.

## 1. Domínio

- [ ] 1.1 `Reserva.expire`, `Reserva.confirm` e `ReservaEncerradaException` (D3), com testes unitários das transições e dos estados finais. Verificar com `./mvnw test` e cobertura do `domain` ≥ 70%

## 2. Devolução atômica (US-24.2)

- [ ] 2.1 `EstoqueLoteRepository.giveBack` e `ReservaRepository.close` (condicional ao estado `ATIVA`)
- [ ] 2.2 `LiberacaoReserva` na camada `application`, com a ordem de locks de D2, e teste unitário com Mockito

## 3. Agendador persistente (US-24.1)

- [ ] 3.1 Migração `V7__reserva_ativa_expira_em.sql` com o índice parcial (D1) e `ReservaRepository.lockExpired` com `FOR UPDATE SKIP LOCKED`
- [ ] 3.2 `ExpiracaoReservaService.expireDue` (D4) e `ReservaExpirationWorker` com `RESERVA_EXPIRATION_INTERVAL`

## 4. Evento (US-24.3)

- [ ] 4.1 Gravar `reservation.expired` na outbox com o `payload` da reserva expirada

## 5. Testes com relógio controlado (US-24.4)

- [ ] 5.1 `ExpiracaoReservaIT`: 9 min 59 s mantém `ATIVA`; 10 min expira, devolve assentos e lotes, grava e publica `reservation.expired`; assentos voltam a ser reserváveis
- [ ] 5.2 `ExpiracaoReservaIT`: reinício do serviço durante o prazo, com banco próprio
- [ ] 5.3 Atualizar `BaseServiceIT` com a versão 7 no histórico do Flyway

## 6. Contagem regressiva na SPA (US-24.5)

- [ ] 6.1 Página `ReservaPage` em `/reservas/:reservaId` (D5) e testes Vitest dos cenários de "Contagem regressiva da reserva" e da rota. Verificar com `npm run lint && npm test && npm run build`

## 7. Documentação e verificação

- [ ] 7.1 Atualizar `services/inventario/README.md`, `frontend/README.md` e `docs/estrutura-mensageria-kafka.md` §9
- [ ] 7.2 Rodar `./mvnw -B spotless:check checkstyle:check verify` no Inventário e `openspec validate us-24-expiracao-reserva --strict`


