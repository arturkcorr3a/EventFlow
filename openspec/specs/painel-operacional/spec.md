# painel-operacional Specification

## Purpose

Define a observabilidade e o painel operacional em tempo real da plataforma EventFlow: exposição de métricas Prometheus em todos os serviços, coleta de lag e DLQ do Kafka, stack pré-configurada no Docker Compose (Prometheus, Kafka Exporter e Grafana) e API/tela própria na SPA para Operador e Admin.

## Requirements

### Requirement: Exposição de métricas Prometheus em todos os serviços
Os cinco microsserviços (`iam`, `inventario`, `checkout`, `emissao`, `telemetria`) e o `gateway` DEVEM (MUST) expor `/actuator/prometheus` com métricas HTTP (`http_server_requests_seconds_bucket`, `http_server_requests_seconds_count`), tag `application` e histogramas habilitados para cálculo de latência p95. Os serviços com Outbox (`inventario`, `checkout`, `emissao`) DEVEM (MUST) expor o gauge `eventflow_outbox_pending`.

#### Scenario: Serviço expõe métricas no formato Prometheus
- **QUANDO** `GET /actuator/prometheus` é chamado na Telemetria
- **ENTÃO** o serviço responde `200` com métricas em formato texto Prometheus contendo `http_server_requests_seconds` e a tag `application="telemetria"`

### Requirement: Stack operacional pré-configurada no Docker Compose
O `docker-compose.yml` DEVE (MUST) incluir `kafka-exporter`, `prometheus` (configurado para raspar os seis serviços e o `kafka-exporter`) e `grafana` (com datasource Prometheus e painel operacional pré-configurados por provisioning) prontos ao subir o ambiente.

#### Scenario: Ambiente sobe com Prometheus, Kafka Exporter e Grafana pré-configurados
- **QUANDO** o ambiente sobe via `docker compose up -d --wait`
- **ENTÃO** `prometheus` e `grafana` ficam saudáveis com o dashboard operacional já provisionado e conectado ao datasource Prometheus

### Requirement: API do painel operacional restrita a Operador e Admin
A Telemetria DEVE (MUST) expor `GET /api/telemetria/operador/painel` (exigindo papel `OPERADOR`) e `GET /api/telemetria/admin/painel` (exigindo papel `ADMIN`), aceitando `janelaMinutos` opcional (`15`, `30` ou `60`, padrão `15`). A resposta DEVE (MUST) trazer vazão total (`vazaoReqPorSegundo`), latência p95 (`latenciaP95Ms`), taxa de erros (`taxaErrosPercentual`), lag total do Kafka (`lagKafkaTotal`), linhas pendentes no Outbox (`outboxPendentes`), mensagens na DLQ (`mensagensDlq`), séries temporais de vazão e latência p95, saúde por serviço (`IAM`, `Inventário`, `Checkout`, `Emissão`, `Telemetria`) e lista de lag por tópico/grupo com tendência. Quando o Prometheus estiver indisponível, o endpoint DEVE (MUST) responder `200` com `fonteDisponivel: false` sem erro `500`.

#### Scenario: Operador consulta o painel operacional
- **QUANDO** um usuário com papel `OPERADOR` chama `GET /api/telemetria/operador/painel?janelaMinutos=15`
- **ENTÃO** a Telemetria responde `200` com os indicadores consolidados, séries, tabela de serviços e lag por tópico/grupo

#### Scenario: Admin consulta o painel operacional pela rota de administração
- **QUANDO** um usuário com papel `ADMIN` chama `GET /api/telemetria/admin/painel`
- **ENTÃO** a Telemetria responde `200` com o mesmo payload operacional

#### Scenario: Cliente ou Organizador tenta acessar o painel operacional
- **QUANDO** um usuário sem papel `OPERADOR` chama `/api/telemetria/operador/painel`, ou sem `ADMIN` chama `/api/telemetria/admin/painel`
- **ENTÃO** a Telemetria responde `403`

### Requirement: Tela de painel operacional na SPA para Operador e Admin
A SPA DEVE (MUST) exibir o painel operacional em `/operador` (para `OPERADOR`) e em `/admin/operacional` (para `ADMIN`, com link "Painel operacional" em `/admin`), apresentando vazão das APIs, latência p95, taxa de erros, lag dos consumidores Kafka, linhas pendentes no Outbox, mensagens na DLQ, gráficos de vazão e latência p95, saúde por serviço e lag por tópico/grupo, com atualização automática periódica e seletor de janela.

#### Scenario: Operador visualiza os indicadores e tabelas em `/operador`
- **QUANDO** o Operador abre `/operador`
- **ENTÃO** a SPA exibe os 6 indicadores principais, os gráficos de vazão e latência p95, a tabela de saúde dos 5 serviços e a tabela de lag do Kafka

#### Scenario: Admin acessa o painel operacional pelo hub de administração
- **QUANDO** o Admin abre `/admin` e navega para `/admin/operacional`
- **ENTÃO** a SPA exibe a mesma tela de painel operacional consultando `/api/telemetria/admin/painel`
