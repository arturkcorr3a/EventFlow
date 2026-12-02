# painel-organizador Specification

## Purpose

Define o painel de vendas em tempo real do Organizador: API REST de consulta dos eventos e métricas do próprio Organizador, isolamento de dono no REST e no WebSocket, e interface em `/organizador` com atualização sem recarregar.

## Requirements

### Requirement: Consulta de eventos e métricas restrita ao Organizador dono
A Telemetria DEVE (MUST) expor `GET /api/telemetria/organizador/eventos` e `GET /api/telemetria/organizador/eventos/{eventoId}/metricas` (com `de` e `ate` opcionais em ISO 8601), exigindo papel `ORGANIZADOR`. A listagem DEVE (MUST) retornar apenas eventos cujo `organizador_usuario_id` em `evento_ref` seja igual ao `sub` do JWT. A consulta de métricas DEVE (MUST) responder `404` quando o evento não existe ou pertence a outro Organizador, `400` quando `de`/`ate` for inválido, e `200` com `acumulado` (`visitas`, `ingressosVendidos`, `receita`, `reservasCriadas`, `reservasExpiradas`, `reservasCanceladas`, `pedidosPagos`, `taxaConversao`, `ocupacaoSetores`) e `janelas` ordenadas por `janelaInicio`.

#### Scenario: Organizador lista apenas os próprios eventos
- **QUANDO** existem eventos publicados pelo Organizador A e pelo Organizador B e o Organizador A chama `GET /api/telemetria/organizador/eventos`
- **ENTÃO** a resposta traz somente os eventos do Organizador A

#### Scenario: Organizador consulta métricas do próprio evento
- **QUANDO** o Organizador A chama `GET /api/telemetria/organizador/eventos/{eventoId}/metricas` para um evento seu
- **ENTÃO** a resposta é `200` com o acumulado, ocupação por setor e série de janelas de 1 minuto

#### Scenario: Organizador tenta consultar evento de outro Organizador
- **QUANDO** o Organizador B chama `GET /api/telemetria/organizador/eventos/{eventoIdDoA}/metricas`
- **ENTÃO** a Telemetria responde `404`

### Requirement: Isolamento de dono e token via query no WebSocket
O endpoint WebSocket `/api/telemetria/organizador/eventos/{eventoId}/ws` DEVE (MUST) aceitar o JWT tanto via cabeçalho `Authorization: Bearer` quanto via parâmetro de query `access_token`, exigindo papel `ORGANIZADOR`, e DEVE (MUST) encerrar a conexão com `POLICY_VIOLATION` quando o evento não pertencer ao `sub` autenticado.

#### Scenario: Conexão WebSocket com access_token na query recebe atualizações
- **QUANDO** o Organizador A conecta em `/api/telemetria/organizador/eventos/{eventoIdDoA}/ws?access_token=<jwt>` e um pagamento é consumido
- **ENTÃO** a conexão recebe a atualização em tempo real

#### Scenario: Outro Organizador tenta assinar WebSocket de evento alheio
- **QUANDO** o Organizador B conecta em `/api/telemetria/organizador/eventos/{eventoIdDoA}/ws`
- **ENTÃO** a conexão é encerrada pelo servidor com `POLICY_VIOLATION`

### Requirement: Painel de vendas em tempo real na SPA
A rota `/organizador` ("Painel do organizador") DEVE (MUST) carregar apenas os eventos do Organizador autenticado, exibir ingressos vendidos, receita em reais, taxa de conversão em percentual, vendas por minuto e ocupação por setor, e atualizar os indicadores e o gráfico automaticamente ao receber mensagens WebSocket, sem recarregar a página.

#### Scenario: Painel exibe indicadores, gráfico e ocupação do evento selecionado
- **QUANDO** o Organizador abre `/organizador` e a API retorna seus eventos e as métricas do primeiro evento
- **ENTÃO** a página mostra ingressos vendidos, receita formatada em R$, conversão em %, vendas por minuto e ocupação por setor

#### Scenario: Atualização em tempo real via WebSocket sem recarregar
- **QUANDO** uma mensagem `AtualizacaoMetrica` chega pelo WebSocket enquanto o Organizador visualiza o evento
- **ENTÃO** os indicadores de receita, ingressos vendidos, conversão e o gráfico por minuto são atualizados imediatamente na tela
