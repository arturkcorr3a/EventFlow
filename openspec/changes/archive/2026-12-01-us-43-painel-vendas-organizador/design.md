# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/painel-organizador`. Parte da branch da US-42 (`metrica_janela`, `metrica_setor_janela`, `AgregadorMetricasService` e `WebSocketMetricaBroadcaster`).

## Goals / Non-Goals

**Goals:** expor API REST isolada por Organizador (`404` para eventos de outro dono), garantir o mesmo isolamento no WebSocket, suportar autenticação WebSocket no navegador e entregar um painel claro, responsivo e em tempo real em `/organizador`.

**Non-Goals:** exportação CSV/PDF, comparação entre eventos simultâneos, painel operacional (US-44).

## Decisions

### D1. Isolamento por `organizador_usuario_id` com `404`

Seguindo a mesma regra da US-14 no Inventário (`autorizacao-rbac`: *"Organizador só altera os próprios eventos"*), consultar métricas de um evento inexistente ou pertencente a outro Organizador retorna `404` sem revelar se o evento existe. A listagem `GET /api/telemetria/organizador/eventos` filtra diretamente por `evento_ref.organizador_usuario_id = :organizadorId`.

No WebSocket (`/api/telemetria/organizador/eventos/{eventoId}/ws`), se o evento não existir em `evento_ref` com `organizador_usuario_id == sub`, o handler fecha a sessão com `CloseStatus.POLICY_VIOLATION` (`1008`).

### D2. Autenticação WebSocket do navegador (`?access_token=`)

A API nativa `WebSocket` dos navegadores não permite enviar o cabeçalho HTTP `Authorization`. Para manter o JWT validado pelo Spring Security Resource Server (assinatura JWKS, emissor, expiração e papel `ORGANIZADOR`), um `BearerTokenResolver` personalizado aceita o parâmetro `access_token` na query string **somente** em caminhos que terminam com `/ws`, preservando o comportamento padrão (cabeçalho `Authorization: Bearer`) em todas as rotas REST e no upgrade feito por clientes não-navegador.

### D3. Gráficos sem dependência externa pesada na SPA

O gráfico de **Vendas por minuto** e as barras de **Ocupação por setor** são renderizados com HTML/CSS semântico e acessível (com `aria-label` e valores formatados em pt-BR), mantendo o bundle leve e os testes Vitest rápidos e determinísticos.

### D4. Merge em tempo real na SPA

Ao receber uma mensagem `AtualizacaoMetrica` do WebSocket, a SPA substitui `acumulado` pelo novo snapshot e atualiza `janelas` substituindo a janela de mesmo `janelaInicio` ou inserindo-a em ordem cronológica. Ao trocar o evento selecionado ou desmontar a tela, o WebSocket anterior é fechado imediatamente.
