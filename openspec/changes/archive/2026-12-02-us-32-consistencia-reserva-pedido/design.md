# Design

## Context

Motivação, critérios e as duas decisões de produto do usuário estão em `proposal.md`; os requisitos, em `specs/consistencia-pedido/spec.md` e no delta de `specs/pedido-estados/spec.md`.

Estado atual relevante:

- **Checkout:** `PedidoService.transicionar(pedidoId, motivo)` (US-27) trava o pedido (`FOR UPDATE`), aplica o motivo, grava `historico_pedido` (aceita ou rejeitada, com `WARN` na rejeição) e, se aceita, a mensagem na outbox. É `@Transactional` e entra na transação de quem o chama. `historico_pedido.motivo` é `text` sem `CHECK`, então um motivo novo não exige migração. O pom já tem `spring-boot-starter-kafka` (US-31), mas não há consumidor.
- **Inventário:** `Reserva.confirm(now)` já existe (US-24, design D3): só aceita reserva `ATIVA` com `now < expiraEm`. `ReservaRepository.lockById` espera o worker de expiração, que trava com `SKIP LOCKED`. `AssentoRepository.lockAssentos`/`changeAssentos` já fazem a troca de estado em ordem de id. O catálogo conta só assentos `LIVRE`, então `RESERVADO`→`VENDIDO` não muda o cache.
- **Referência de consumo:** a Telemetria (US-41) tem `KafkaConsumerConfig` (`DefaultErrorHandler` + `ExponentialBackOffWithMaxRetries(3)` + `DeadLetterPublishingRecoverer` para `<tópico>.DLT` na mesma partição), `EnvelopeParser`, `MensagemInvalidaException` não retentável, `evento_processado` com `INSERT ... ON CONFLICT DO NOTHING` e `ack-mode: record` com `enable-auto-commit: false`.
- **Trabalho paralelo:** a US-28 mexe no `PedidoController`, em `PedidoService.criar`, em `PedidoIT`, `AuthorizationIT` e no bloco `eventflow:` do `application.yaml` do Checkout; esta mudança não toca nesses pontos (arquivo de decisões compartilhadas, §4).

## Goals / Non-Goals

**Goals:**

- Consumidores idempotentes nos dois serviços, com o efeito e o `evento_processado` numa só transação.
- Reaproveitar a máquina de estados da US-27 e a regra de confirmação da US-24, sem duplicar regra de negócio no consumidor.
- Tornar a corrida pagamento × expiração observável (histórico, log e métrica), sem compensá-la.

**Non-Goals:**

- Compensação da corrida (estorno, ou confirmar a reserva antes de cobrar): US-30.
- Biblioteca comum de consumo entre serviços: cada serviço é um projeto Maven independente; o padrão é copiado e adaptado, como o outbox da US-31.
- Evento de "reserva confirmada": não existe no contrato de mensageria.

## Decisions

### D1. Camadas do consumidor, no padrão da Telemetria

Em cada serviço: `messaging/KafkaConsumerConfig` (retentativa e DLT), `messaging/EnvelopeParser` (envelope e só os campos do payload que o consumidor usa), `messaging/MensagemInvalidaException` (não retentável) e um `@KafkaListener` por tópico (`ReservaKafkaConsumer` no Checkout, `PedidoKafkaConsumer` no Inventário). O listener filtra o `eventType`, extrai os campos e chama um caso de uso em `application`, que é quem abre a transação. Porta `application/EventoProcessadoRepository` com adaptador `persistence/JdbcEventoProcessadoRepository` (`ON CONFLICT DO NOTHING`, devolve se a linha é nova).

*Alternativa:* deixar a transação no listener. Rejeitada: o `ArchitectureTest` separa adaptadores de casos de uso, e o teste unitário do caso de uso fica sem Kafka.

### D2. Transação: registrar o `eventId` primeiro, depois o efeito

O caso de uso (`@Transactional`) faz `registrarSeNovo(consumidor, eventId, tópico, agora)`; se a linha já existia, devolve sem efeito. Senão aplica o efeito. Como tudo está na mesma transação, uma falha no efeito desfaz também o registro, e a retentativa encontra o `eventId` livre. Duas entregas concorrentes da mesma mensagem (rebalanceamento) se resolvem pela chave primária de `evento_processado`: a segunda espera a primeira e insere zero linhas.

O consumidor grava `consumidor = 'checkout'` ou `'inventario'` (nome do grupo) e `origem` = tópico, como a Telemetria.

### D3. Checkout: pedido pela reserva, transição pelo caso de uso da US-27

Classe nova `application/EncerramentoReservaService` com `encerrar(eventId, origem, reservaId, motivo)`. Busca o id do pedido por `reserva_id` (`PedidoRepository.findIdByReservaId`, método novo; a coluna é `UNIQUE`, então há índice) e chama `PedidoService.transicionar(pedidoId, motivo)`, que trava o pedido e grava histórico e outbox na transação já aberta. `PedidoService.criar` e o controller não mudam.

O listener mapeia `reservation.expired` → `RESERVA_EXPIRADA` e `reservation.cancelled` → `RESERVA_CANCELADA`; `reservation.created` e tipos desconhecidos são ignorados sem gravar nada (mensageria §3.2).

**Reserva sem pedido:** é o caso comum (reservou e não abriu o checkout). Registra o `eventId`, escreve log `DEBUG` e conclui. *Alternativas:* não registrar (perderia a prova de que a mensagem foi vista, e uma reentrega repetiria a busca; inofensivo, mas inconsistente com os demais casos) ou mandar à DLT (encheria a DLT com o fluxo normal). Rejeitadas.

**Pedido já `PAGO` ou `EXPIRADO`:** a máquina de estados rejeita e grava `aceita = false` com `WARN`; o consumidor conclui a mensagem normalmente (a rejeição não é exceção, D2 da US-27). Do lado do Checkout, essa linha rejeitada `PAGO`→`EXPIRADO` é o registro da corrida.

### D4. Motivo `RESERVA_CANCELADA` (decisão do usuário)

`MotivoTransicao.RESERVA_CANCELADA(EXPIRADO, {RESERVADO, AGUARDANDO})`, mesmas origens de `RESERVA_EXPIRADA`. Sem estado novo e sem migração. O `order.status-changed` leva `motivo = RESERVA_CANCELADA`, o que deixa a Emissão (US-37) diferenciar a mensagem ao cliente.

### D5. Inventário: confirmação pela regra existente da US-24

Classe nova `application/ConfirmacaoPagamentoService` com `confirmar(eventId, origem, pedidoId, reservaId)`:

1. `registrarSeNovo`; se repetida, termina.
2. `reservas.lockById(reservaId)` (espera o worker de expiração se ele estiver com a linha).
3. Inexistente → conflito `NAO_ENCONTRADA`. `CONFIRMADA` → log `INFO` e termina (nada a fazer, não é conflito). Não aberta (`isOpen(now)` falso: `EXPIRADA`, `CANCELADA` ou `ATIVA` vencida) → conflito com o estado (`ATIVA` vencida é registrada como `ATIVA_VENCIDA`).
4. Aberta → `reserva.confirm(now)`; trava os assentos (ordem de id), `changeAssentos(RESERVADO → VENDIDO)` e `ReservaRepository.confirm` (`UPDATE ... SET estado = 'CONFIRMADA' WHERE estado = 'ATIVA'`, falha se a reserva mudou). Ordem de travas igual à da US-23/24: reserva, assentos; os lotes não são tocados, pois a quantidade já saiu do lote na reserva.

Usa `now` (instante do consumo), não `pagoEm`, porque é a regra da spec `reserva-assentos` ("Pagamento depois do prazo, antes do worker" é recusado). *Alternativa:* aceitar se `pagoEm < expiraEm`, tolerando o atraso do consumidor. Rejeitada nesta história: mudaria um requisito existente, e com o worker rodando a cada 1 s a janela de uma reserva `ATIVA` vencida é de cerca de 1 s; o caso relevante é a reserva já `EXPIRADA`, que as duas regras tratam igual. Fica registrado como insumo da US-30.

Nenhum evento é publicado na confirmação: não há tipo no contrato (mensageria §5.2) e os assentos já não estavam à venda.

### D6. Conflito: log, métrica e mensagem concluída (decisão do usuário)

O conflito escreve `WARN` com pedido, reserva e estado e incrementa o contador Micrometer `eventflow.reserva.pagamento.conflito` com a tag `estado` (`eventflow_reserva_pagamento_conflito_total` no Prometheus, já exposto em `/actuator/prometheus`). O `eventId` fica registrado, então a mensagem repetida não conta de novo. O contador é incrementado depois do commit (`TransactionSynchronization.afterCommit`), para que uma transação desfeita e retentada não conte duas vezes.

*Alternativa:* exceção e DLT, como a §6.2 da mensageria manda para "violação de regra de negócio". Rejeitada pela decisão do usuário: o conflito é um fato a investigar e compensar (US-30), não uma mensagem a reprocessar. Ver "Conflitos com os documentos".

### D7. Retentativa, DLT e configuração

`DefaultErrorHandler` com `ExponentialBackOffWithMaxRetries(3)`, intervalo inicial 1 s e multiplicador 2 (1 s, 2 s, 4 s), `DeadLetterPublishingRecoverer` para `<tópico>.DLT` na mesma partição e `MensagemInvalidaException` não retentável. `spring.kafka.consumer`: `group-id` (`checkout`/`inventario`), `auto-offset-reset: earliest`, `enable-auto-commit: false`; `spring.kafka.listener.ack-mode: record`.

Os parâmetros da retentativa ficam num bloco novo de topo `consumer.retry.*` (`initial-interval-ms`, `multiplier`, `max-attempts`), logo após o bloco `spring:`, nos dois serviços. No Checkout não podem ir para `eventflow:` (bloco da US-28, decisões §4); no Inventário o mesmo nome mantém a simetria.

### D8. Validação do payload

Envelope: `eventId` UUID, `eventType` texto, `schemaVersion` inteiro, `payload` objeto. Para os tipos tratados, `schemaVersion` deve ser 1 e só os campos usados são exigidos: `reservaId` no `reservation.*`; `pedidoId` e `reservaId` no `order.paid`. Campos desconhecidos ou não usados são ignorados (regra de evolução da mensageria §4). Falha de validação → `MensagemInvalidaException` → DLT sem retentativa.

### D9. Consumidores desligados por padrão nos testes

`src/test/resources/application.properties` com `spring.kafka.listener.auto-startup=false` nos dois serviços. Os ITs existentes (`PedidoIT`, `AuthorizationIT`, `BaseServiceIT`, `ReservaIT`...) apontam `KAFKA_BOOTSTRAP_SERVERS` para `localhost:9094`, que é a porta do Kafka do Compose: com os consumidores ligados, um `./mvnw verify` com o Compose de pé entraria nos grupos reais `checkout`/`inventario` e consumiria mensagens do ambiente local contra o banco do teste. Os ITs novos ligam os consumidores por argumento (`--spring.kafka.listener.auto-startup=true`), que tem precedência. Assim `PedidoIT` e `AuthorizationIT` (da US-28) não precisam mudar.

### D10. Testes

- Unitários: domínio (`RESERVA_CANCELADA` nas tabelas de transição), casos de uso com Mockito (idempotência, reserva sem pedido, conflitos, contador), parser do envelope e listeners.
- ITs com PostgreSQL e Kafka reais (Testcontainers): `ConsistenciaPedidoIT` no Checkout (pedido criado por HTTP com `Idempotency-Key`, Inventário falso por HTTP, mensagens produzidas em `inventario.reservas`) e `ConfirmacaoPagamentoIT` no Inventário (reserva criada por HTTP, mensagens em `checkout.pedidos`). Falha transitória: no Checkout, contexto separado com um `EventoProcessadoRepository` `@Primary` que falha; no Inventário, assento já `VENDIDO` fora do fluxo, que faz `changeAssentos` falhar a cada tentativa.

## Conflitos com os documentos

1. **Mensageria §6.2** diz que "violação de regra de negócio" vai direto à DLT. O pagamento de reserva encerrada é concluído com log e métrica (decisão do usuário). A §6.2 ganha a exceção explícita.
2. **Modelo de dados §12, pendências 1 e 2:** passam a decididas (cancelamento → `EXPIRADO` com `RESERVA_CANCELADA`; corrida só detectada, compensação na US-30).
3. **Arquitetura C4 §5.3 (Consumidor de Eventos de Reserva)** diz que o Checkout consome também `reservation.created` e registra o consumo; a mensageria §3.2 lista só `expired` e `cancelled` e manda ignorar sem gravar os demais. Seguida a mensageria. A C4 também descreve o consumidor de `order.paid` do Inventário sem a condição "só se `ATIVA`". As duas linhas do C4 não são alteradas aqui; ficam apontadas no PR para revisão.
4. **Mensageria §5.3** lista exemplos de `motivo`; ganha `RESERVA_CANCELADA`.

## Risks / Trade-offs

- [Corrida entre criação do pedido e expiração: o Checkout lê a reserva `ATIVA` por HTTP, a reserva expira e o `reservation.expired` é consumido antes do commit do pedido] → o consumidor não acha pedido e conclui; o pedido fica `RESERVADO` com `expiraEm` vencido. A janela é de milissegundos. Mitigação parcial: um `order.paid` desse pedido cai no conflito do Inventário (D6). A US-30 deve recusar iniciar pagamento depois de `expiraEm` do pedido.
- [Pago no prazo, consumido depois do prazo] → vira conflito `ATIVA_VENCIDA` (D5). Janela de ~1 s com o worker padrão.
- [Conflito sem compensação: cliente pago sem lugar] → é a decisão do usuário; log, métrica e histórico `PAGO`→`EXPIRADO` rejeitado no Checkout dão o rastro para a US-30.
- [`evento_processado` cresce sem limpeza] → mesma situação da Telemetria; a limpeza depois da retenção dos tópicos (modelo §9.2) fica para uma história de operação.
- [Mensagem para um tipo não tratado com JSON inválido vai à DLT] → o envelope é validado antes de olhar o tipo, como na Telemetria; o produtor é sempre um outbox, então é improvável.

## Migration Plan

- `V5__evento_processado.sql` (Checkout) e `V8__evento_processado.sql` (Inventário): só criam tabela, sem dados. O Flyway aplica V5 sem a V4 da US-28 num banco novo; depois do merge das duas, um banco que já tinha V5 recebe a V4 fora de ordem só se `outOfOrder` estiver ligado. Como não há ambiente com dados persistentes além do Compose local, basta recriar o volume do `checkout_db` se a ordem de merge for US-32 antes da US-28; o `BaseServiceIT` verifica a lista final em banco novo.
- Rollback: reverter o PR; as tabelas `evento_processado` ficam sem uso.
- Os tópicos e DLTs já existem (`infra/kafka/create-topics.sh`).
