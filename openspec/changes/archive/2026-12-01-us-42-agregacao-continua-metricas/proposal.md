# Proposal

## Why

A US-42 (Épico E8 · Telemetria e painéis em tempo real) pede que as métricas de venda e navegação sejam calculadas continuamente em janelas de 1 minuto e no acumulado, permitindo acompanhar o desempenho de um evento sem esperar relatórios em lote. Na US-41 implementamos a ingestão dos cinco tópicos Kafka e a deduplicação transacional em `evento_processado`, deixando o ponto de extensão `ManipuladorEventoDominio`. Falta agregar os eventos em `metrica_janela` e `metrica_setor_janela`, calcular conversão e ocupação por setor e publicar atualizações em tempo real para o WebSocket.

Critérios de aceitação da história:

1. Agrega, em janelas de 1 minuto e acumulado: vendas, receita, reservas criadas, expiradas e canceladas, conversão visita→compra e ocupação por setor.
2. Reprocessar eventos não duplica os totais.
3. Os agregados ficam persistidos para consulta histórica.

## What Changes

- **Definição de métricas e janelas no domínio (`US-42.1`):** tipos puros em `domain` (`JanelaMetrica`, `IncrementoMetrica`, `MetricaJanela`, `OcupacaoSetor`, `MetricasAcumuladas`, `AtualizacaoMetrica`) com truncamento por *event time* para o início do minuto UTC, cálculo de conversão (`pedidos_pagos / visitas`) e ocupação por setor (`lugares_vendidos / capacidade`).
- **Agregação contínua e idempotente (`US-42.2`):** `AgregadorMetricasService` implementa `ManipuladorEventoDominio` e roda dentro da mesma transação ACID de `IngestaoEventosService` (`evento_processado` + incremento atômico na janela), garantindo que eventos reprocessados não dupliquem totais e eventos fora de ordem caiam na janela do seu carimbo de tempo original.
- **Persistência histórica e WebSocket (`US-42.3`):** migração `V3__metricas_telemetria.sql` criando `metrica_janela` e `metrica_setor_janela`, repositório JDBC com `INSERT ... ON CONFLICT DO UPDATE` atômico e consultas de histórico/acumulado, e publicação pós-commit (`afterCommit`) para clientes WebSocket conectados em `/api/telemetria/organizador/eventos/{eventoId}/ws` (`spring-boot-starter-websocket`).
- **Testes de duplicação, fora de ordem e WebSocket (`US-42.4`):** testes unitários cobrindo domínio e agregador + `AgregacaoMetricasIT` com PostgreSQL e Kafka reais via Testcontainers e cliente WebSocket real.
- **Documentos:** `services/telemetria/README.md`, `docs/arquitetura-c4.md` e `docs/modelo-dados-conceitual.md`.

Fora do escopo: endpoints REST e tela do Painel do Organizador (US-43); Painel Operacional (US-44).

## Capabilities

### New Capabilities

- `agregacao-metricas`: agregação contínua em janelas de 1 minuto e acumulado, persistência histórica, idempotência sob reprocessamento e eventos fora de ordem, e push em tempo real via WebSocket.

### Modified Capabilities

Nenhuma capability consolidada muda de contrato.

## Impact

- **Telemetria:** adiciona `spring-boot-starter-websocket`; nova migração `V3__metricas_telemetria.sql` (`BaseServiceIT` passa a esperar migrações 1, 2 e 3); novo handler WebSocket sob `/api/telemetria/organizador/eventos/{eventoId}/ws` (já protegido por `ROLE_ORGANIZADOR` em `SecurityConfig` e roteado pelo API Gateway em `/api/telemetria/**`).
- **Dependência de branch:** parte da branch `feat/US-41-ingestao-eventos-navegacao`.
