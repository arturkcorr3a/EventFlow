# Tasks

Os grupos seguem os itens do cartão da US-44 (US-44.1 a US-44.3).

## 1. Exposição de métricas Prometheus nos serviços (US-44.1)

- [x] 1.1 Adicionar `micrometer-registry-prometheus` e configurar `management.endpoints.web.exposure.include: health,prometheus` + histogramas HTTP em `iam`, `inventario`, `checkout`, `emissao`, `telemetria` e `gateway`
- [x] 1.2 Adicionar gauge resiliente `eventflow_outbox_pending` em `inventario`, `checkout` e `emissao`

## 2. Coleta de lag do Kafka e stack no Docker Compose (US-44.2, US-44.3)

- [ ] 2.1 Criar `infra/prometheus/prometheus.yml`, provisioning do Grafana (`infra/grafana/provisioning/**`) e dashboard pré-configurado `infra/grafana/dashboards/painel-operacional.json`
- [ ] 2.2 Adicionar `kafka-exporter`, `prometheus` e `grafana` ao `docker-compose.yml` (com healthchecks e `PROMETHEUS_URL` na Telemetria) e atualizar `scripts/check-environment.sh`

## 3. API do painel operacional na Telemetria (US-44.3)

- [ ] 3.1 Criar modelo de domínio (`PainelOperacional`, `SaudeServico`, `LagConsumidor`, `PontoSerieOperacional`, `EstadoServico`, `TendenciaLag`) e caso de uso `PainelOperacionalService` + testes unitários
- [ ] 3.2 Implementar `PrometheusMetricasClient` (consulta PromQL via `RestClient` com degradação graciosa) e `OperacionalController` (`GET /api/telemetria/operador/painel` e `GET /api/telemetria/admin/painel`)
- [ ] 3.3 Criar testes unitários e `PainelOperacionalIT` (Testcontainers) cobrindo `/actuator/prometheus`, RBAC e degradação graciosa; validar com `./mvnw spotless:check checkstyle:check verify`

## 4. Tela de painel operacional na SPA (US-44.3)

- [ ] 4.1 Criar `frontend/src/api/painelOperacional.ts` + testes unitários
- [ ] 4.2 Criar `frontend/src/pages/operador/OperadorDashboardPage.tsx` (protótipo A-01), conectar `/operador` e `/admin/operacional`, adicionar link em `/admin`, estilos em `index.css` e `OperadorDashboardPage.test.tsx`; validar com `npm run lint && npm test && npm run build`

## 5. Documentação e arquivamento

- [ ] 5.1 Atualizar `services/telemetria/README.md`, `frontend/README.md`, `infra/README.md`, `README.md` e `docs/arquitetura-c4.md`
- [ ] 5.2 Consolidar `openspec/specs/painel-operacional/spec.md` e arquivar `openspec/changes/us-44-painel-operacional/`
