# Proposal: Painel operacional da plataforma (US-44)

## Why

Operadores e Administradores precisam acompanhar a saúde técnica dos microsserviços, do API Gateway e do cluster Kafka em tempo real — vazão, latência p95, taxa de erros, lag dos consumidores, pendências no Outbox e mensagens em DLQ — para detectar gargalos e agir antes que um pico de vendas seja afetado.

## What Changes

- **US-44.1 · Exposição de métricas Prometheus nos serviços:** adicionar `micrometer-registry-prometheus` aos cinco microsserviços (`iam`, `inventario`, `checkout`, `emissao`, `telemetria`) e ao `gateway`, expondo `/actuator/prometheus` com tag `application` e histogramas de latência HTTP (`http.server.requests`), além de gauge `eventflow_outbox_pending` nos serviços com Outbox (`inventario`, `checkout`, `emissao`).
- **US-44.2 · Coleta do lag do Kafka e stack de observabilidade no Compose:** incluir `kafka-exporter`, `prometheus` (pré-configurado em `infra/prometheus/prometheus.yml`) e `grafana` (pré-configurado com datasource Prometheus e painel `Painel operacional` em `infra/grafana/`) no `docker-compose.yml`, prontos ao subir o ambiente.
- **US-44.3 · API e tela própria na SPA (protótipo A-01):** adicionar `GET /api/telemetria/operador/painel` (`OPERADOR`) e `GET /api/telemetria/admin/painel` (`ADMIN`) na Telemetria consultando o Prometheus com degradação graciosa, e implementar a tela `OperadorDashboardPage` em `/operador` e `/admin/operacional` (linkada a partir de `/admin`) com atualização contínua a cada 5 s.

## Impact

- `services/{iam,inventario,checkout,emissao,telemetria,gateway}/pom.xml` e `application.yaml`.
- `services/{inventario,checkout,emissao}/.../OutboxMetrics.java`.
- `infra/prometheus/prometheus.yml`, `infra/grafana/provisioning/**`, `infra/grafana/dashboards/painel-operacional.json`, `docker-compose.yml`, `scripts/check-environment.sh`.
- `services/telemetria/` (domínio, aplicação, cliente Prometheus, controlador e testes).
- `frontend/src/api/painelOperacional.ts`, `frontend/src/pages/operador/OperadorDashboardPage.tsx`, `frontend/src/app/routes.tsx`, `frontend/src/pages/pages.tsx`.
