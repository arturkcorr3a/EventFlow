# Proposal

## Why

A US-41 (Épico E8 · Telemetria e painéis em tempo real) pede que visitas, cliques e etapas de compra sejam registrados para que o Organizador entenda como o público chega até a compra. Hoje o serviço `services/telemetria/` possui apenas o esqueleto base (US-11) e a validação de JWT/RBAC (US-14), sem API de coleta de navegação, sem SDK de rastreamento na SPA e sem consumidores dos tópicos Kafka.

Critérios de aceitação da história:

1. A SPA envia eventos de navegação (visualização de evento, seleção de assento, início de checkout) para uma API de coleta que os publica no Kafka.
2. O serviço de Telemetria consome os tópicos de navegação e de domínio (reservas, pedidos, pagamentos, ingressos).
3. A coleta é assíncrona e nunca atrasa a navegação do Cliente.

## What Changes

- **API de coleta leve (`US-41.1`):** novo endpoint público `POST /api/telemetria/navegacao` que recebe um lote de eventos de navegação (`sessaoId` + lista `eventos[]`), valida o lote, associa `clienteId` ao `sub` do JWT quando o visitante está autenticado (ou nulo quando anônimo), publica cada item no tópico `telemetria.navegacao` (`eventType = navigation.recorded`, chave `sessaoId`, `acks=1`, sem outbox) e responde `202 Accepted` de forma não bloqueante — mesmo se o Kafka falhar (descartando com aviso em log).
- **SDK de rastreamento na SPA (`US-41.2`):** módulo `frontend/src/api/telemetria.ts` com `sessaoId` por sessão de navegador, fila em memória com envio em lote (por tamanho ou intervalo) e flush em `visibilitychange`/`pagehide` com `keepalive: true`, sem nunca bloquear ou lançar erro na navegação. Exposição das funções `trackVisualizacaoEvento`, `trackSelecaoAssento` e `trackInicioCheckout`, integração com o token da sessão no `Layout` e instrumentação imediata de `VISUALIZACAO_EVENTO` em `EventoPage`.
- **Consumidores Kafka no serviço de Telemetria (`US-41.3`):** consumidores no grupo `telemetria` para os cinco tópicos previstos em `docs/estrutura-mensageria-kafka.md`: `telemetria.navegacao` (`navigation.recorded`), `inventario.eventos` (`event.published`), `inventario.reservas` (`reservation.created`, `reservation.expired`, `reservation.cancelled`), `checkout.pedidos` (`order.paid`, ignorando `order.status-changed`) e `emissao.ingressos` (`ticket.issued`). Consumo idempotente com `evento_processado` na mesma transação ACID da persistência (`evento_navegacao`, `evento_ref` e `setor_ref`), confirmação manual de offset, retentativa com *backoff* exponencial (3 tentativas: 1 s, 2 s, 4 s) e encaminhamento à DLT (`<tópico>.DLT`, mesma partição) para falhas esgotadas ou mensagens inválidas.
- **Migração Flyway `V2__ingestao_telemetria.sql`:** cria `evento_ref`, `setor_ref`, `evento_navegacao` e `evento_processado` em `telemetria_db`.
- **Documentos:** `services/telemetria/README.md`, `services/telemetria/.env.example`, `frontend/README.md`, `docs/arquitetura-c4.md`, `docs/modelo-dados-conceitual.md` e `docs/estrutura-mensageria-kafka.md`.

Fora do escopo: agregação contínua em janelas de 1 minuto (`METRICA_JANELA` e `METRICA_SETOR_JANELA`, US-42); painel de vendas do Organizador (US-43); painel operacional (US-44); telas de seleção de assento e checkout na SPA (E4/E5 — o SDK já exporta as funções para serem chamadas quando essas telas entrarem).

## Capabilities

### New Capabilities

- `ingestao-telemetria`: API pública de coleta assíncrona de navegação (`POST /api/telemetria/navegacao`) e consumidores Kafka idempotentes com retry/DLT para navegação e tópicos de domínio.
- `spa-telemetria`: SDK de rastreamento em lote na SPA e instrumentação da página de evento.

### Modified Capabilities

- `autorizacao-rbac`: incluir `POST /api/telemetria/navegacao` em `Requirement: Rotas públicas`, pois visitantes anônimos navegam no catálogo e enviam eventos com `clienteId` nulo, conforme `docs/modelo-dados-conceitual.md` (§8), `docs/estrutura-mensageria-kafka.md` (§5.6) e `docs/arquitetura-c4.md` (§5.5).

## Impact

- **Telemetria:** adiciona `spring-boot-starter-kafka` e `testcontainers-kafka`; `KAFKA_BOOTSTRAP_SERVERS` passa a ser obrigatória em `RequiredEnvironmentVariables` (já passada pelo `docker-compose.yml`); novas tabelas em `V2__ingestao_telemetria.sql`; `SecurityConfig` libera `POST /api/telemetria/navegacao`.
- **SPA:** novo módulo `src/api/telemetria.ts`, ponte de token em `Layout.tsx`, rastreamento em `EventoPage.tsx` e limpeza da fila entre testes em `src/test/setup.ts`.
- **Outras histórias:** US-42 conectará o agregador de janelas ao `IngestaoEventosService` já transacional e idempotente; E4/E5 chamarão `telemetria.trackSelecaoAssento` e `telemetria.trackInicioCheckout`.
