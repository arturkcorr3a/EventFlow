# Tasks

Os grupos seguem os itens do cartão da US-43 (US-43.1 a US-43.3).

## 1. API de consulta de agregados por Organizador (US-43.1)

- [x] 1.1 Criar `EventoResumo` (`domain`), `PainelOrganizador` (`domain`), consultas por `organizadorUsuarioId` em `MetricasRepository` / `JdbcMetricasRepository` e `PainelOrganizadorService` (`application`) com testes unitários
- [x] 1.2 Implementar `OrganizadorMetricasController` (`GET /api/telemetria/organizador/eventos` e `GET /api/telemetria/organizador/eventos/{eventoId}/metricas`) com validação de período (`400`) e `404` para evento alheio/inexistente + testes unitários

## 2. Propriedade e token no WebSocket + Testcontainers (US-43.1, US-43.3)

- [x] 2.1 Permitir `access_token` na query string apenas para rotas `*/ws` em `SecurityConfig`, verificar propriedade do evento em `WebSocketMetricaBroadcaster` (`POLICY_VIOLATION` para outro Organizador) e atualizar `AgregacaoMetricasIT`
- [x] 2.2 Criar `PainelOrganizadorIT` com PostgreSQL e Kafka reais cobrindo listagem restrita, consulta de métricas com filtros, `404` para outro Organizador, `403` para `CLIENTE` e WebSocket com `access_token` e rejeição de outro Organizador; rodar `./mvnw spotless:check checkstyle:check verify`

## 3. Painel do Organizador na SPA (US-43.2, US-43.3)

- [ ] 3.1 Criar `frontend/src/api/painelOrganizador.ts` (chamadas REST + cliente WebSocket com reconexão e merge de janelas) + testes unitários
- [ ] 3.2 Criar `frontend/src/pages/organizador/OrganizadorDashboardPage.tsx`, estilos em `index.css`, conectar `/organizador` em `routes.tsx` e criar `OrganizadorDashboardPage.test.tsx`; rodar `npm run lint && npm test && npm run build`

## 4. Documentação e arquivamento

- [ ] 4.1 Atualizar `services/telemetria/README.md`, `frontend/README.md` e `docs/arquitetura-c4.md`
- [ ] 4.2 Consolidar `openspec/specs/painel-organizador/spec.md` e arquivar `openspec/changes/us-43-painel-vendas-organizador/`
