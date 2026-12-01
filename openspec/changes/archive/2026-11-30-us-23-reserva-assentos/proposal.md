# Proposal

## Why

A US-23 ([cartão no Trello](https://trello.com/c/NWEImt7O)) pede que o Cliente reserve os assentos escolhidos com a garantia de que ninguém mais os leva. É o núcleo da regra de zero sobre-venda do enunciado e a porta de entrada do fluxo de compra (E5). O E3 já está no Inventário: eventos e outbox (US-18), mapa de assentos (US-19), lotes com a regra de lote vigente (US-20) e catálogo com cache (US-21). Faltam a reserva e o travamento dos lugares.

Critérios de aceitação da história:

1. A reserva de vários assentos é tudo ou nada: se um deles não estiver livre, nenhum é reservado e a API devolve 409 com os assentos em conflito.
2. Em setor de pista, a quantidade é decrementada atomicamente e nunca fica negativa.
3. Com 500 requisições simultâneas para o mesmo assento, exatamente uma reserva é criada.
4. A reserva publica `reservation.created` com o prazo de expiração.

## What Changes

- **Tabelas `reserva` e `reserva_item`** (migração `V6`) conforme o [modelo de dados](../../../../docs/modelo-dados-conceitual.md) §5, referenciando `evento`, `setor`, `lote` e `assento` das US-18 a US-20.
- **Rota `POST /api/inventario/reservas`** (exige JWT): recebe o evento, os assentos de setores numerados e as quantidades de setores de pista; cria a reserva `ATIVA` com `expira_em = criada_em + 10 min` numa única transação, ou devolve `409` com os assentos e setores em conflito sem gravar nada.
- **Rota `GET /api/inventario/reservas/{id}`**: o dono consulta a própria reserva (usada pela SPA a partir da US-24).
- **Travamento dos lugares:** assentos com `FOR UPDATE SKIP LOCKED` e escrita condicional de `LIVRE` a `RESERVADO`; lotes travados e decrementados sem ficar negativos (`assento.estado` e `lote.quantidade_disponivel`, que as US-19 e US-20 já deixaram para as reservas).
- **Lote vigente:** cada lugar recebe o preço do lote que a regra `LoteVigente` da US-20 põe à venda; quando ele esgota no meio da reserva, os lugares restantes vão para o lote que o esgotamento libera.
- **`reservation.created` pela outbox da US-18:** a reserva grava a mensagem na mesma transação, e o relay existente a publica. O mapa de tópicos do publicador ganha `RESERVA` → `inventario.reservas`.
- **Cache do catálogo (US-21):** a reserva chama o `CatalogoInvalidador`, como o comentário da interface pede às histórias de reserva, porque a disponibilidade mostrada pelo catálogo muda.

Fora do escopo: expiração (US-24) e cancelamento (US-25); consumo de `order.paid` e `EVENTO_PROCESSADO` (US-32); mapa ao vivo por WebSocket (US-22); regras por papel na reserva (US-14); lock no Redis (design D1).

## Capabilities

### New Capabilities

- `reserva-assentos`: criação e consulta da reserva temporária, com alocação tudo ou nada, contador atômico de pista, lote vigente e o evento `reservation.created`. As US-24 e US-25 vão estender esta capability com expiração e cancelamento.

### Modified Capabilities

- `outbox-inventario` (US-18): o requisito "Publicação no Kafka" passa a citar o tópico de cada agregado, com `RESERVA` → `inventario.reservas` além de `EVENTO` → `inventario.eventos`.

## Impact

- **Inventário (`services/inventario`):** migração `V6`; código de domínio, aplicação, persistência e API da reserva, com portas próprias (`AssentoRepository` e `EstoqueLoteRepository`) ao lado das portas de mapa e lotes das US-19 e US-20; uma entrada no mapa de tópicos do `KafkaPublicadorMensagens`; `ClockConfig` aceita um relógio registrado pelos testes; `SecurityConfig` fica pública para o teste do controlador.
- **API:** novas rotas `POST /api/inventario/reservas` e `GET /api/inventario/reservas/{id}`. O gateway já roteia `/api/inventario/**` e preserva `Authorization`, então não muda.
- **Kafka:** primeiro produtor do tópico `inventario.reservas`, que a US-09 já cria.
- **Documentos:** `services/inventario/README.md`, `docs/modelo-dados-conceitual.md` §13 e `docs/estrutura-mensageria-kafka.md` §9 (estado atual).
