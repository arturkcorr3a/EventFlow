# Telemetria

Ingestão e agregação dos eventos de navegação e de compras publicados no Kafka, alimentando os painéis de métricas em tempo real para organizadores e operadores.

## Estrutura

Projeto Spring Boot gerado a partir de [`services/_template`](../_template/) com `scripts/new-service.sh`. Os pacotes em `src/main/java/br/pucrs/eventflow/telemetria/` seguem as camadas da [arquitetura C4](../../docs/arquitetura-c4.md) (seção 5):

| Pacote | Papel |
|---|---|
| `api` | Controladores HTTP/WebSocket, sob o prefixo `/api/telemetria` |
| `application` | Casos de uso e portas de saída |
| `domain` | Regras de negócio em Java puro (alvo da cobertura mínima de 70%) |
| `persistence` | Acesso ao banco `telemetria_db` |
| `messaging` | Consumidores e produtores Kafka |
| `workers` | Tarefas agendadas |
| `config` | Configuração do Spring |

O teste `ArchitectureTest` (ArchUnit) impede dependências fora dessas regras.

Nomes: só os termos de domínio ficam em português (por exemplo, `Reserva`, `Pedido`, `EstadoReserva`), alinhados ao [modelo de dados](../../docs/modelo-dados-conceitual.md). O resto do código (classes técnicas, métodos, variáveis, testes, comentários e mensagens de log) fica em inglês, como em `ReservaRepository` e `PedidoController`.

## Configuração

| Variável | Obrigatória | Padrão | Uso |
|---|---|---|---|
| `DB_URL` | Sim | — | URL JDBC do banco `telemetria_db` |
| `DB_USER` | Sim | — | Usuário do banco |
| `DB_PASSWORD` | Sim | — | Senha do banco |
| `PORT` | Não | `8085` | Porta HTTP |
| `KEYCLOAK_ISSUER_URI` | Sim | — | Emissor esperado no `iss` do JWT (`http://localhost:8180/realms/eventflow`) |
| `KEYCLOAK_JWK_SET_URI` | Sim | — | Chaves públicas (JWKS) do realm, para validar a assinatura do JWT |
| `KAFKA_BOOTSTRAP_SERVERS` | Sim | — | Endereço do broker Kafka para publicação da navegação (`acks=1`) e consumo dos 5 tópicos (US-41) |
| `PROMETHEUS_URL` | Não | `http://localhost:9090` | Endereço da API HTTP do Prometheus consultada pelo painel operacional (US-44) |

As variáveis reservadas são definidas no `docker-compose.yml` para as histórias indicadas e ainda não são lidas pelo código. Sem uma variável obrigatória, o serviço não sobe e informa qual está faltando (`RequiredEnvironmentVariables`). Valores de exemplo estão em [`.env.example`](.env.example).

As migrações ficam em `src/main/resources/db/migration` e são aplicadas pelo Flyway na subida. A `V1__base.sql` não cria tabelas; as novas migrações começam em `V2`.

## Autorização

Toda rota sob `/api/telemetria` exige um access token do realm `eventflow`, validado pelas chaves públicas (JWKS), pelo emissor e pela expiração; sem token válido, `401`. Os papéis vêm de `realm_access.roles` (US-14), por prefixo de caminho:

| Rota | Papel exigido |
|---|---|
| `POST /api/telemetria/navegacao` | Pública (JWT opcional: `sub` preenche `clienteId`) |
| `/api/telemetria/admin/**` | `ADMIN` |
| `/api/telemetria/organizador/**` | `ORGANIZADOR` |
| `/api/telemetria/operador/**` | `OPERADOR` |
| demais rotas de `/api/telemetria` | qualquer papel |

Papel insuficiente recebe `403`, e nenhum papel substitui outro. Além de `/actuator/health`, apenas `POST /api/telemetria/navegacao` (US-41) aceita chamadas sem token. A matriz completa está na spec [`autorizacao-rbac`](../../openspec/specs/autorizacao-rbac/spec.md).

## Ingestão de eventos (US-41)

- **API de coleta (`POST /api/telemetria/navegacao`):** recebe lotes JSON (`sessaoId` + 1 a 50 eventos `VISUALIZACAO_EVENTO`, `SELECAO_ASSENTO` com `setorId` ou `INICIO_CHECKOUT`), publica assincronamente em `telemetria.navegacao` (`acks=1`, chave `sessaoId`, sem outbox) e responde `202 Accepted` mesmo se o Kafka estiver indisponível (registrando aviso em log).
- **Consumidores Kafka (grupo `telemetria`, commit manual):** consomem `telemetria.navegacao` (`navigation.recorded`), `inventario.eventos` (`event.published`), `inventario.reservas` (`reservation.*`), `checkout.pedidos` (`order.paid`; ignora `order.status-changed`) e `emissao.ingressos` (`ticket.issued`). A deduplicação ocorre via `evento_processado` na mesma transação ACID da persistência (`evento_navegacao`, `evento_ref` e `setor_ref`). Mensagens inválidas vão direto a `<tópico>.DLT` na mesma partição; falhas transitórias passam por 3 retentativas com *backoff* exponencial (1 s, 2 s, 4 s) antes da DLT.

## Agregação contínua de métricas (US-42)

- **Janelas de 1 minuto e acumulado (`V3__metricas_telemetria.sql`):** `AgregadorMetricasService` roda dentro da mesma transação ACID da ingestão, incrementando `metrica_janela` (`visitas`, `ingressos_vendidos`, `receita`, `reservas_criadas`, `reservas_expiradas`, `reservas_canceladas`, `pedidos_pagos`) e `metrica_setor_janela` (`lugares_vendidos`) por *event time* truncado ao minuto UTC. Reprocessar um `eventId` não duplica totais e eventos fora de ordem caem na janela histórica correta.
- **Tempo real (WebSocket):** após o commit da transação (`afterCommit`), `WebSocketMetricaBroadcaster` envia o snapshot JSON da janela e do acumulado para sessões conectadas em `/api/telemetria/organizador/eventos/{eventoId}/ws` (exige papel `ORGANIZADOR`).

## Painel de vendas do Organizador (US-43)

- **API REST de consulta (`OrganizadorMetricasController`):** exige papel `ORGANIZADOR`. `GET /api/telemetria/organizador/eventos` lista apenas os eventos de `evento_ref` cujo `organizador_usuario_id` é igual ao `sub` do JWT. `GET /api/telemetria/organizador/eventos/{eventoId}/metricas` (com `de` e `ate` opcionais em ISO 8601; padrão das últimas 24 h) devolve `acumulado` (`visitas`, `ingressosVendidos`, `receita`, `reservasCriadas`, `reservasExpiradas`, `reservasCanceladas`, `pedidosPagos`, `taxaConversao`, `ocupacaoSetores`) e a série `janelas` ordenada por `janelaInicio`. Retorna `400` para período inválido e `404` quando o evento não existe ou pertence a outro Organizador.
- **Isolamento e autenticação no WebSocket:** `SecurityConfig` aceita o JWT via query `?access_token=<jwt>` apenas em rotas terminadas em `/ws` (além de `Authorization: Bearer`), e `WebSocketMetricaBroadcaster` valida que o `eventoId` pertence ao `sub` autenticado — encerrando a conexão com `POLICY_VIOLATION` (`1008`) caso contrário.

## Painel operacional da plataforma (US-44)

- **Métricas Prometheus (`/actuator/prometheus`):** exposto nos cinco serviços e no gateway com tag `application` e histogramas HTTP para latência p95; `inventario`, `checkout` e `emissao` também expõem `eventflow_outbox_pending`.
- **API operacional (`OperacionalController`):** `GET /api/telemetria/operador/painel` (exige `OPERADOR`) e `GET /api/telemetria/admin/painel` (exige `ADMIN`), aceitando `janelaMinutos` (`15`, `30` ou `60`, padrão `15`). Consulta o Prometheus (`PROMETHEUS_URL`) para consolidar vazão, latência p95, taxa de erros, lag dos consumidores Kafka, Outbox pendente, mensagens na DLQ, saúde por serviço e lag por tópico/grupo com degradação graciosa (`fonteDisponivel: false`) se o Prometheus estiver fora do ar.

## Executar localmente

O [`docker-compose.yml`](../../docker-compose.yml) da raiz sobe o serviço com o banco e as demais dependências (passo a passo no [README da raiz](../../README.md#ambiente-local)):

```bash
docker compose up -d --wait telemetria
curl http://localhost:8085/actuator/health
```

Para rodar o serviço fora do contêiner (pela IDE ou com o Maven), suba as dependências pelo Compose e pare o contêiner do serviço, que usa a mesma porta. O [`.env.example`](.env.example) já aponta para o PostgreSQL do Compose:

```bash
docker compose up -d --wait telemetria && docker compose stop telemetria
set -a; source .env.example; set +a
./mvnw spring-boot:run
```

Os logs saem em JSON (formato ECS), uma linha por entrada.

## Verificações

| Comando | O que faz |
|---|---|
| `./mvnw spotless:apply` | Formata o código (google-java-format) |
| `./mvnw spotless:check checkstyle:check` | Lint, como na pipeline |
| `./mvnw test` | Testes unitários e regras de arquitetura |
| `./mvnw verify` | Unitários, integração com Testcontainers (requer Docker) e cobertura do domínio |
| `docker build -t eventflow-telemetria .` | Imagem do serviço |
