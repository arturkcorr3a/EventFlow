# Proposal

## Why

A US-27 ([cartão no Trello](https://trello.com/c/y3TgK12Z)) abre o épico E5 no Checkout: o Cliente precisa que o pedido avance por estados claros, para saber sempre em que ponto está a compra. Hoje o serviço `checkout` é só o esqueleto da US-11, sem tabelas nem rotas; as histórias seguintes do épico (US-28 idempotência, US-30 pagamento, US-32 consumo de `reservation.*`) dependem do agregado `Pedido` e da sua máquina de estados.

Critérios de aceitação da história:

1. Estados: Criado, Reservado, Aguardando, Pago, Expirado.
2. Transições permitidas: Criado→Reservado (reserva confirmada), Reservado→Aguardando (pagamento iniciado), Aguardando→Pago (pagamento aprovado), Reservado ou Aguardando→Expirado (prazo vencido), Aguardando→Reservado (pagamento recusado, dentro do prazo).
3. Qualquer outra transição é rejeitada e registrada; Pago e Expirado são estados finais.
4. Cada transição grava histórico com data e hora e publica o evento correspondente via Outbox.

## What Changes

- **Domínio (sem Spring):** agregado `Pedido` com `ItemPedido`, `EstadoPedido` e a máquina de estados completa. Cada transição é pedida por um motivo (`RESERVA_CONFIRMADA`, `PAGAMENTO_INICIADO`, `PAGAMENTO_APROVADO`, `PAGAMENTO_RECUSADO`, `RESERVA_EXPIRADA`) que define o destino; o domínio aceita ou rejeita e devolve o registro de histórico.
- **Banco (`V3__pedido.sql`):** tabelas `pedido`, `item_pedido` e `historico_pedido` do modelo de dados (seção 6), com `reserva_id` único e `versao` para concorrência. A tabela `outbox` (`V2__outbox.sql`) e o núcleo de escrita vêm idênticos aos da US-31.
- **Caso de uso de transição:** aplica um motivo a um pedido na mesma transação que grava `historico_pedido` e a mensagem na outbox (`order.status-changed`, ou `order.paid` quando o destino é `PAGO`). Uma transição rejeitada também grava histórico, com `aceita = false`, é registrada em log e não muda o pedido nem publica evento. É a porta que as US-30 e US-32 vão chamar.
- **API `/api/checkout/pedidos`** (JWT de qualquer papel):
  - `POST /api/checkout/pedidos` com `{ "reservaId" }`: consulta a reserva no Inventário com o token do cliente, confere que está `ATIVA` e no prazo, copia os dados do evento, dos setores e do cliente, cria o pedido e o leva de Criado a Reservado. Respostas `201`, `404`, `409`, `503`. Rota pronta para receber o filtro de `Idempotency-Key` da US-28, sem exigi-lo ainda.
  - `GET /api/checkout/pedidos/{pedidoId}`: estado atual, itens e histórico de transições aceitas, só para o dono.
- **Documentação:** diagrama de estados no modelo de dados (seção 6) e seção do pedido no README do Checkout.

Fora do escopo: relay e publicação no Kafka (US-31); `Idempotency-Key` (US-28); `PAGAMENTO`, gateway e webhook (US-30); consumo de `reservation.*` (US-32); tela de checkout na SPA.

## Capabilities

### New Capabilities

- `pedido-estados`: pedido do Checkout criado a partir de uma reserva do Inventário, sua máquina de estados, o histórico de transições aceitas e rejeitadas e os eventos de pedido gravados na outbox.

### Modified Capabilities

Nenhuma.

## Impact

- **Checkout:** pacotes `domain`, `application`, `persistence`, `api` e um novo adaptador `inventario` (cliente HTTP do Inventário, previsto no C4 §5.3); `V2__outbox.sql` e `V3__pedido.sql`; `ArchitectureTest` ganha a regra do pacote novo; `application.yaml` ganha o bloco `eventflow:` com a URL do Inventário (`INVENTARIO_URL`, já passada pelo Compose).
- **Inventário:** nenhuma mudança; o Checkout usa `GET /api/inventario/reservas/{id}` e `GET /api/inventario/catalogo/eventos/{id}`, que já existem.
- **Kafka:** as mensagens `order.status-changed` e `order.paid` ficam na outbox com agregado `PEDIDO`; a publicação em `checkout.pedidos` depende da US-31.
- **Documentos:** `docs/modelo-dados-conceitual.md` (diagrama de estados e status das entidades do Checkout) e `services/checkout/README.md`.
- **Outras histórias:** núcleo de outbox idêntico ao da US-31 (ordem de merge sugerida US-31 → US-27); US-28, US-30 e US-32 constroem sobre a rota de criação e o caso de uso de transição.
