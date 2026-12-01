# Tasks

Os grupos seguem os itens do cartão da US-41 (US-41.1, US-41.2 e US-41.3). Comandos `./mvnw` em `services/telemetria/` e `npm` em `frontend/`.

## 1. Configuração Kafka e domínio (US-41.1, US-41.3)

- [x] 1.1 Adicionar `spring-boot-starter-kafka` e `testcontainers-kafka` em `services/telemetria/pom.xml`, configurar `application.yaml`, tornar `KAFKA_BOOTSTRAP_SERVERS` obrigatória em `RequiredEnvironmentVariables`, atualizar `.env.example`, `RequiredEnvironmentVariablesTest`, `BaseServiceIT` e `AuthorizationIT`
- [x] 1.2 Modelar em `domain` os tipos puros e validações de navegação e domínio (`TipoNavegacao`, `ItemNavegacao`, `LoteNavegacao`, `EventoNavegacao`, `EventoPublicado`, `SetorPublicado`, `TipoSetor`, `EventoReserva`, `EstadoReserva`, `ItemReserva`, `PedidoPago`, `ItemPedidoPago`, `IngressosEmitidos`, `ItemIngressoEmitido`, `TelemetriaInvalidaException`) com testes unitários cobrindo ≥ 70% de `domain`

## 2. Persistência e API de coleta leve (US-41.1)

- [x] 2.1 Criar migração `V2__ingestao_telemetria.sql` (`evento_ref`, `setor_ref`, `evento_navegacao`, `evento_processado`), portas de repositório em `application` e `JdbcTelemetriaRepository` em `persistence`
- [x] 2.2 Implementar `ColetaNavegacaoService` (`application`), porta `PublicadorNavegacao` e `KafkaPublicadorNavegacao` (`messaging`, `acks=1`, envelope comum, chave `sessaoId`, tolerante a falhas) com testes unitários
- [x] 2.3 Liberar `POST /api/telemetria/navegacao` em `SecurityConfig`, implementar `NavegacaoController` (`202` / `400`, extração opcional de `sub` do JWT), testes unitários do controller e cenários de autorização em `AuthorizationIT`

## 3. Consumidores dos tópicos de navegação e domínio (US-41.3)

- [x] 3.1 Implementar `IngestaoEventosService` (`application`) com deduplicação transacional em `evento_processado`, persistência de `evento_navegacao` e `evento_ref`/`setor_ref` e testes unitários
- [x] 3.2 Implementar `EnvelopeParser`, `TelemetriaKafkaConsumer` e `KafkaConsumerConfig` (`messaging`: 5 tópicos, grupo `telemetria`, commit manual, `DefaultErrorHandler` com backoff exponencial 1s/2s/4s e `DeadLetterPublishingRecoverer` para `<tópico>.DLT`, ignorando `order.status-changed`) com testes unitários
- [x] 3.3 Criar `IngestaoTelemetriaIT` com Testcontainers (PostgreSQL e Kafka reais) cobrindo coleta anônima/autenticada/broker fora, consumo dos 5 tópicos, idempotência, tipo ignorado, mensagem inválida na DLT e retry + DLT em falha transitória; verificar `./mvnw spotless:check checkstyle:check verify`

## 4. SDK de rastreamento em lote na SPA (US-41.2)

- [x] 4.1 Implementar `frontend/src/api/telemetria.ts` (lote por tamanho/tempo, `sessaoId`, `visibilitychange`/`pagehide` com `keepalive: true`, token opcional e falha silenciosa) + testes unitários em `telemetria.test.ts` e reset em `src/test/setup.ts`
- [x] 4.2 Conectar provedor de token no `Layout.tsx`, rastrear `VISUALIZACAO_EVENTO` em `EventoPage.tsx` e adicionar testes em `Catalogo.test.tsx`; verificar `npm run lint && npm test && npm run build`

## 5. Documentação e arquivamento

- [x] 5.1 Atualizar `services/telemetria/README.md`, `frontend/README.md`, `docs/arquitetura-c4.md`, `docs/modelo-dados-conceitual.md` e `docs/estrutura-mensageria-kafka.md`
- [ ] 5.2 Consolidar specs em `openspec/specs/` e arquivar `openspec/changes/us-41-ingestao-eventos-navegacao/` em `openspec/changes/archive/2026-12-01-us-41-ingestao-eventos-navegacao/`
