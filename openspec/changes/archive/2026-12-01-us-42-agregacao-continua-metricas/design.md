# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/agregacao-metricas`. Parte da branch da US-41, que já consome os cinco tópicos Kafka no grupo `telemetria` com transação ACID e tabela `evento_processado`.

## Goals / Non-Goals

**Goals:** calcular e persistir continuamente todas as métricas exigidas em janelas de 1 minuto (por *event time*) e no acumulado; garantir idempotência exata em reprocessamentos; suportar eventos fora de ordem; publicar atualizações pós-commit via WebSocket; manter cobertura ≥ 70% em `domain`.

**Non-Goals:** API REST de painéis e gráficos na SPA (US-43 e US-44).

## Decisions

### D1. Agregação no consumidor transacional (mesma transação ACID de `evento_processado`)

Em vez de adicionar um segundo pipeline em Kafka Streams (que exigiria outro armazenamento de estado e não compartilharia a transação ACID com `evento_processado`), o `AgregadorMetricasService` implementa `ManipuladorEventoDominio` e é invocado por `IngestaoEventosService` dentro da mesma transação `@Transactional` que grava `evento_processado`.

Se a mensagem já foi processada, `registrarSeNovo` retorna `false` e o agregador não é chamado. Se a transação falhar, tanto `evento_processado` quanto o incremento da janela sofrem rollback juntos.

### D2. Janela de 1 minuto por *event time* e tratamento de eventos fora de ordem

Cada evento é alocado à janela `instante.truncatedTo(ChronoUnit.MINUTES)` (UTC), usando o carimbo de tempo do próprio evento (`ocorridoEm`, `criadaEm`, `encerradaEm`/`expiraEm`, `pagoEm`, `emitidoEm`) e nunca o relógio de processamento. Assim, eventos que chegam atrasados ou fora de ordem incrementam corretamente a janela histórica a que pertencem via `INSERT ... ON CONFLICT (evento_id, janela_inicio) DO UPDATE SET col = tabela.col + EXCLUDED.col`.

Mapeamento alinhado a `docs/estrutura-mensageria-kafka.md` (§3.2):
- `navigation.recorded` (`VISUALIZACAO_EVENTO`): `visitas += 1`
- `reservation.created` (`ATIVA`): `reservas_criadas += 1`
- `reservation.expired` (`EXPIRADA`): `reservas_expiradas += 1`
- `reservation.cancelled` (`CANCELADA`): `reservas_canceladas += 1`
- `order.paid`: `pedidos_pagos += 1`, `receita += valorTotal` e `lugares_vendidos += qtd` por `setorId` em `metrica_setor_janela`
- `ticket.issued`: `ingressos_vendidos += ingressos.size()`

### D3. Ausência de FK física em `metrica_janela` e `metrica_setor_janela`

Pelo mesmo motivo documentado na US-41 (D3): eventos de reserva, pagamento ou navegação podem chegar antes de `event.published` em tópicos distintos. Portanto `metrica_janela` e `metrica_setor_janela` não possuem FK física para `evento_ref`/`setor_ref`. A consulta de ocupação por setor faz `LEFT JOIN` entre `setor_ref` e o somatório de `metrica_setor_janela` (cobrindo setores com 0 vendas e também setores vendidos cujo `event.published` ainda não chegou).

### D4. Publicação pós-commit para o WebSocket

`AgregadorMetricasService` registra um `TransactionSynchronization.afterCommit` (ou executa diretamente quando não há transação ativa) para chamar `PublicadorAtualizacaoMetrica.publicar(...)`, garantindo que transações desfeitas nunca enviem atualizações ao WebSocket.

`WebSocketMetricaBroadcaster` (`api`) expõe `/api/telemetria/organizador/eventos/{eventoId}/ws` usando `spring-boot-starter-websocket` (`TextWebSocketHandler`), aproveitando a rota existente `/api/telemetria/**` no API Gateway e a exigência `ROLE_ORGANIZADOR` já configurada em `SecurityConfig`.

## Risks / Trade-offs

- **Múltiplas instâncias da Telemetria com sessões WebSocket em memória** → cada instância entrega às sessões conectadas nela; no ambiente Docker Compose há uma instância do serviço, e a interface `PublicadorAtualizacaoMetrica` permite trocar para broker pub/sub (ex.: Redis) sem alterar o domínio ou a aplicação.

## Migration Plan

`V3__metricas_telemetria.sql` cria `metrica_janela` e `metrica_setor_janela` com índices para consulta histórica por evento e período.
