# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/ingestao-telemetria`, `specs/spa-telemetria` e `specs/autorizacao-rbac`. O `docker-compose.yml` já passa `KAFKA_BOOTSTRAP_SERVERS=kafka:9092` ao serviço `telemetria`, e `infra/kafka/create-topics.sh` já cria os cinco tópicos e suas respectivas DLTs (`.DLT`) com as partições e retenções da seção 7 de `docs/estrutura-mensageria-kafka.md`.

## Goals / Non-Goals

**Goals:** cobrir os três critérios da US-41 (API leve assíncrona com `202`, SDK em lote não bloqueante na SPA e consumidores dos cinco tópicos com idempotência, retry exponencial e DLT), mantendo cobertura ≥ 70% no pacote `domain` e testes de integração reais com PostgreSQL e Kafka via Testcontainers.

**Non-Goals:** cálculo de `METRICA_JANELA` / `METRICA_SETOR_JANELA` (US-42), endpoints de consulta de painéis (US-43/US-44) e telas de reserva/checkout na SPA (E4/E5).

## Decisions

### D1. Rota pública com autenticação opcional em `POST /api/telemetria/navegacao`

A spec consolidada `autorizacao-rbac` (US-14) listava como públicas apenas `/actuator/health`, o catálogo/imagens do Inventário e a sessão do IAM. Porém, `docs/modelo-dados-conceitual.md` (§8), `docs/estrutura-mensageria-kafka.md` (§5.6) e `docs/arquitetura-c4.md` (§5.5) definem explicitamente que a ingestão de navegação aceita visitantes anônimos (`clienteId = null`) e usuários autenticados (`clienteId = sub` do JWT).

Decisão: liberar `POST /api/telemetria/navegacao` com `permitAll()` no `SecurityConfig` da Telemetria e atualizar `autorizacao-rbac` via delta `MODIFIED`. Quando o cabeçalho `Authorization: Bearer` estiver presente, o Spring Security Resource Server (e o API Gateway na borda) continua validando o JWT e preenchendo `@AuthenticationPrincipal Jwt`; o controlador lê `clienteId` exclusivamente de `jwt.getSubject()` (nunca do corpo da requisição). Sem `Authorization`, `clienteId` é `null`.

### D2. Lote na API de coleta e publicação assíncrona `acks=1` sem outbox

O item US-41.2 exige envio em lote pela SPA. Portanto, `POST /api/telemetria/navegacao` aceita `{ "sessaoId": "...", "eventos": [ ... ] }` com 1 a 50 eventos por requisição. Cada item é validado pelo domínio (`LoteNavegacao` / `ItemNavegacao`): `eventoId` UUID obrigatório, `tipo` em `{VISUALIZACAO_EVENTO, SELECAO_ASSENTO, INICIO_CHECKOUT}`, `setorId` obrigatório quando `tipo == SELECAO_ASSENTO`, e `ocorridoEm` opcional (padrão `clock.instant()`).

Conforme `docs/estrutura-mensageria-kafka.md` (§6.1), a publicação vai direto ao Kafka com `acks=1` e `enable.idempotence=false` (exigido pelo Kafka 4 quando `acks != all`), sem gravar em banco antes do broker e sem outbox. A publicação usa `KafkaTemplate.send("telemetria.navegacao", sessaoId, envelope)` de forma não bloqueante (com `whenComplete` registrando falhas em log) e timeout curto de bloqueio (`max.block.ms=1000`), capturando exceções síncronas do produtor para que a API sempre responda `202 Accepted` mesmo com o Kafka indisponível.

No envelope JSON (§4), `eventId` é um UUID gerado na API, `eventType` é `navigation.recorded`, `schemaVersion` é `1`, `source` é `telemetria`, `aggregateId` é `eventoId` (UUID válido) e a chave de partição Kafka do registro é `sessaoId` (§3.1, §3.4 e §5.6).

### D3. Ausência de FK física entre `evento_navegacao` e `evento_ref`

No modelo conceitual (`docs/modelo-dados-conceitual.md` §8), `EVENTO_NAVEGACAO` referencia `EVENTO_REF`. Como `telemetria.navegacao` e `inventario.eventos` são tópicos independentes no Kafka, não há garantia de ordem entre eles: um evento de navegação pode ser consumido antes do `event.published`, ou um visitante pode acessar um UUID ainda não sincronizado. Uma chave estrangeira física causaria falhas em cascata na DLT. Portanto, `evento_navegacao.evento_id` é armazenado como `UUID NOT NULL` indexado, sem FK física para `evento_ref`, enquanto `setor_ref.evento_id` mantém `REFERENCES evento_ref(evento_id) ON DELETE CASCADE` (ambos chegam na mesma mensagem `event.published`). Além disso, `evento_navegacao` inclui `setor_id UUID` anulável para preservar o `setorId` de `SELECAO_ASSENTO` (§5.6).

### D4. Consumidores idempotentes, retry exponencial e DLT

Os cinco tópicos são consumidos no grupo `telemetria` com `enable-auto-commit=false` e `AckMode.RECORD` (confirmação manual após sucesso da transação):

- `telemetria.navegacao` → `navigation.recorded`: grava `evento_processado` e `evento_navegacao` na mesma transação ACID.
- `inventario.eventos` → `event.published`: grava `evento_processado` e faz upsert de `evento_ref` e `setor_ref` na mesma transação ACID.
- `inventario.reservas` → `reservation.created`, `reservation.expired`, `reservation.cancelled`: valida o domínio (`EventoReserva`) e grava `evento_processado` na transação ACID, acionando o ponto de extensão `ManipuladorEventoDominio` (onde a US-42 plugará a agregação em janelas).
- `checkout.pedidos` → `order.paid`: valida `PedidoPago` e grava `evento_processado` + hook de domínio; tipos não tratados como `order.status-changed` são ignorados sem erro e sem gravar `evento_processado` (§3.2).
- `emissao.ingressos` → `ticket.issued`: valida `IngressosEmitidos` e grava `evento_processado` + hook de domínio.

Política de erro (`DefaultErrorHandler`):
- `MensagemInvalidaException` (JSON inválido, envelope sem campos obrigatórios, `schemaVersion` desconhecida para tipo tratado ou violação de validação de domínio) é marcada como *not retryable* e enviada direto a `<tópico>.DLT` na mesma partição (`DeadLetterPublishingRecoverer`).
- Falhas transitórias são retentadas 3 vezes com `ExponentialBackOff` (1 s, 2 s, 4 s, configuráveis por propriedade para acelerar os testes de integração) e depois enviadas a `<tópico>.DLT` na mesma partição.

### D5. SDK de rastreamento em lote na SPA

`frontend/src/api/telemetria.ts` mantém uma fila em memória e um `sessaoId` persistido em `sessionStorage` (`eventflow:telemetria:sessaoId`, com fallback em memória). `trackVisualizacaoEvento`, `trackSelecaoAssento` e `trackInicioCheckout` validam o formato UUID (evitando poluir lotes com URLs inválidas), empilham de forma síncrona e agendam envio em lote (padrão: a cada 2 s ou ao atingir 10 eventos, além de flush automático em `visibilitychange` para `hidden` e `pagehide`). O envio usa `fetch` com `keepalive: true` para não ser abortado ao sair da página e captura qualquer falha silenciosamente para nunca impactar a navegação.

## Risks / Trade-offs

- **Perda eventual de eventos de navegação se o Kafka cair ou a aba fechar abruptamente** → comportamento explicitamente aceito pela arquitetura (`docs/modelo-dados-conceitual.md` §8 e `docs/estrutura-mensageria-kafka.md` §6.1) para não atrasar o cliente.
- **Consumidor em `telemetria` com `spring.kafka.bootstrap-servers` obrigatório** → `BaseServiceIT` e `AuthorizationIT` passam `KAFKA_BOOTSTRAP_SERVERS` (com listeners desativados via `spring.kafka.listener.auto-startup=false` nos testes que não sobem Kafka, evitando ruído de reconexão).

## Migration Plan

`V2__ingestao_telemetria.sql` cria `evento_ref`, `setor_ref`, `evento_navegacao` e `evento_processado` com índices de consulta e idempotência.
