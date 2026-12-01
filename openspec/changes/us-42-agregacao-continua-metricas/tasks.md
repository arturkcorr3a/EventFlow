# Tasks

Os grupos seguem os itens do cartão da US-42 (US-42.1 a US-42.4). Comandos `./mvnw` em `services/telemetria/`.

## 1. Definição de métricas e janelas (US-42.1)

- [x] 1.1 Modelar em `domain` os tipos puros `JanelaMetrica`, `IncrementoMetrica`, `MetricaJanela`, `OcupacaoSetor`, `MetricasAcumuladas` e `AtualizacaoMetrica`, com cálculo de conversão visita→compra e ocupação por setor + testes unitários cobrindo ≥ 70% de `domain`

## 2. Persistência histórica (US-42.3)

- [x] 2.1 Criar migração `V3__metricas_telemetria.sql` (`metrica_janela` e `metrica_setor_janela`), atualizar `BaseServiceIT`, criar porta `MetricasRepository` em `application` e `JdbcMetricasRepository` em `persistence` com upsert atômico e consultas históricas/acumuladas

## 3. Agregação contínua e WebSocket (US-42.2, US-42.3)

- [ ] 3.1 Implementar `AgregadorMetricasService` (`application`, implementando `ManipuladorEventoDominio`) com mapeamento de todos os eventos para janelas de 1 minuto por *event time*, cálculo acumulado e disparo pós-commit (`afterCommit`) para `PublicadorAtualizacaoMetrica` + testes unitários
- [ ] 3.2 Adicionar `spring-boot-starter-websocket`, implementar `WebSocketMetricaBroadcaster` e `WebSocketConfig` em `api` (`/api/telemetria/organizador/eventos/{eventoId}/ws`) com testes unitários

## 4. Testes de integração (US-42.4)

- [ ] 4.1 Criar `AgregacaoMetricasIT` com PostgreSQL e Kafka reais via Testcontainers cobrindo janelas de 1 minuto, acumulado, conversão, ocupação por setor, eventos duplicados, eventos fora de ordem e entrega em tempo real via cliente WebSocket; rodar `./mvnw spotless:check checkstyle:check verify`

## 5. Documentação e arquivamento

- [ ] 5.1 Atualizar `services/telemetria/README.md`, `docs/arquitetura-c4.md` e `docs/modelo-dados-conceitual.md`
- [ ] 5.2 Consolidar `openspec/specs/agregacao-metricas/spec.md` e arquivar `openspec/changes/us-42-agregacao-continua-metricas/` em `openspec/changes/archive/2026-12-01-us-42-agregacao-continua-metricas/`
