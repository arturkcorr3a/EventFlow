# Proposal

## Why

A US-43 (Épico E8 · Telemetria e painéis em tempo real) entrega ao Organizador um painel em tempo real com as vendas do seu evento para apoiar decisões de lotes e divulgação. A US-42 já calcula e persiste continuamente as métricas em `metrica_janela` e `metrica_setor_janela` e transmite atualizações via WebSocket. Faltam a API REST de consulta isolada por Organizador (`US-43.1`), a tela do painel na SPA com gráficos e indicadores (`US-43.2`) e a assinatura em tempo real pelo navegador (`US-43.3`).

Critérios de aceitação da história:

1. Mostra ingressos vendidos, receita, ocupação por setor, vendas por minuto e conversão.
2. Atualiza sem recarregar (WebSocket) e mostra apenas os eventos do próprio Organizador.

## What Changes

- **API REST de consulta do Organizador (`US-43.1`):**
  - `GET /api/telemetria/organizador/eventos`: lista apenas os eventos de `evento_ref` cujo `organizador_usuario_id` é igual ao `sub` do JWT (`ROLE_ORGANIZADOR`).
  - `GET /api/telemetria/organizador/eventos/{eventoId}/metricas` (com `de` e `ate` opcionais em ISO 8601): valida que `eventoId` pertence ao Organizador autenticado (`404` se inexistente ou de outro Organizador) e devolve o acumulado (`visitas`, `ingressosVendidos`, `receita`, `reservas*`, `pedidosPagos`, `taxaConversao`, `ocupacaoSetores`) e a série histórica por minuto (`janelas`).
- **Isolamento de dono e autenticação de navegador no WebSocket (`US-43.3`):**
  - `SecurityConfig` aceita `access_token` na query string apenas para a rota WebSocket `/api/telemetria/organizador/eventos/*/ws` (pois a API `WebSocket` do navegador não envia cabeçalho `Authorization`), mantendo a validação JWKS/emissor/expiração e `ROLE_ORGANIZADOR`.
  - `WebSocketMetricaBroadcaster` verifica que o evento pertence ao `sub` do JWT autenticado (encerrando com `CloseStatus.POLICY_VIOLATION` se pertencer a outro Organizador).
- **Tela de painel do Organizador na SPA (`US-43.2`, `US-43.3`):**
  - Substitui o placeholder de `/organizador` pela página real `OrganizadorDashboardPage` com seletor de eventos do Organizador, indicador `Ao vivo`, KPIs (ingressos vendidos, receita, conversão visita→compra, pedidos pagos, visitas e reservas), gráfico de vendas por minuto e barras de ocupação por setor.
  - Assina o WebSocket do evento selecionado e atualiza indicadores e gráfico em tempo real sem recarregar a página.
- **Documentos:** `services/telemetria/README.md`, `frontend/README.md` e `docs/arquitetura-c4.md`.

Fora do escopo: Painel operacional (US-44).

## Capabilities

### New Capabilities

- `painel-organizador`: API REST de métricas por Organizador com isolamento de dono, verificação de propriedade no WebSocket e tela em tempo real na SPA (`/organizador`).

### Modified Capabilities

Nenhuma capability consolidada muda de contrato.

## Impact

- **Telemetria:** consultas por `organizador_usuario_id` em `evento_ref`, novo `OrganizadorMetricasController`, verificação de propriedade no `WebSocketMetricaBroadcaster` e `BearerTokenResolver` com suporte a `access_token` no upgrade WebSocket.
- **SPA:** novos `src/api/painelOrganizador.ts`, `src/pages/organizador/OrganizadorDashboardPage.tsx` e testes Vitest; `src/app/routes.tsx` aponta `/organizador` para a página real.
- **Dependência de branch:** parte da branch `feat/US-42-agregacao-continua-metricas`.
