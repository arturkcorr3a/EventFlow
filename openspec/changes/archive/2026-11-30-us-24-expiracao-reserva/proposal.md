# Proposal

## Why

A US-24 ([cartão no Trello](https://trello.com/c/NQ4AX5dR)) pede que reservas não pagas expirem em exatamente 10 minutos, para que os assentos voltem à venda. É a segunda metade da regra central do enunciado ("expiração estrita de reservas temporárias"). A US-23 já grava `expira_em = criada_em + 10 min` e a outbox, mas nada encerra uma reserva vencida: hoje ela segura os lugares para sempre.

Critérios de aceitação da história:

1. Uma reserva não confirmada até 10 minutos após a criação é expirada e seus assentos voltam a Livre numa única transação.
2. A expiração publica `reservation.expired` no Kafka.
3. Uma confirmação de pagamento que chega depois da expiração não reativa a reserva.
4. O mecanismo funciona mesmo se o serviço reiniciar durante o prazo.

## What Changes

- **Worker de expiração** no Inventário: a cada `RESERVA_EXPIRATION_INTERVAL` (padrão 1 s) ele varre no PostgreSQL as reservas `ATIVA` com `expira_em <= agora`, com `FOR UPDATE SKIP LOCKED`, e expira cada uma. Como o prazo está no banco e não num temporizador em memória, um reinício do serviço não perde nenhuma expiração.
- **Devolução atômica** (`LiberacaoReserva`), reaproveitada pela US-25: numa transação, a reserva vai a `EXPIRADA` com `encerrada_em`, os assentos voltam de `RESERVADO` a `LIVRE`, cada lote recebe de volta os lugares dos seus itens e a outbox recebe o evento. O cache do catálogo (US-21) é invalidado depois do commit. Os locks seguem a ordem da US-23 (reserva, assentos por id, lotes por id).
- **`reservation.expired`** na outbox, com o mesmo `payload` de `reservation.created`, publicado pelo relay da US-18 em `inventario.reservas` (mapeado na US-23).
- **Estados finais no domínio:** `Reserva.expire(agora)` e `Reserva.confirm(agora)`. A confirmação de uma reserva `EXPIRADA` ou `CANCELADA`, ou de uma `ATIVA` já vencida, é recusada. O consumo de `order.paid`, que chama a confirmação, é da US-32.
- **Contagem regressiva na SPA:** página `/reservas/:reservaId` com os lugares, o valor e o tempo restante em `mm:ss`, que mostra "Reserva expirada" ao chegar a zero.

Fora do escopo: cancelamento pelo cliente (US-25); consumo de `order.paid` e compensação do pagamento tardio (US-32, risco 1 do modelo de dados §12); eventos de chave expirada do Redis (design D1).

## Capabilities

### New Capabilities

Nenhuma.

### Modified Capabilities

- `reserva-assentos`: ganha os requisitos de expiração, devolução atômica, estados finais e prazo visível na SPA.
- `spa-base`: o requisito "Rotas iniciais" ganha `/reservas/:reservaId`.

## Impact

- **Inventário:** migração `V7` (índice das reservas ativas por prazo), `EstoqueLoteRepository.giveBack`, `ReservaRepository.lockExpired` e `close`, `LiberacaoReserva`, `ExpiracaoReservaService`, `ReservaExpirationWorker` e a variável opcional `RESERVA_EXPIRATION_INTERVAL`.
- **SPA:** página `ReservaPage` e rota `/reservas/:reservaId`.
- **Kafka:** novo tipo `reservation.expired` em `inventario.reservas`, já previsto na estrutura de mensageria §5.2.
- **Documentos:** `services/inventario/README.md`, `frontend/README.md` (rotas), `docs/estrutura-mensageria-kafka.md` §9.
- **Outras histórias:** parte da branch da US-23 (`feat/US-23-reserva-assentos`), que precisa ser integrada antes.
