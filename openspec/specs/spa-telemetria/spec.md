# spa-telemetria Specification

## Purpose

Define o SDK de rastreamento de navegação na SPA com envio em lote assíncrono e a instrumentação de visualização de evento.

## Requirements

### Requirement: SDK de rastreamento com envio em lote
A SPA DEVE (MUST) fornecer um SDK de rastreamento que mantém um `sessaoId` por sessão de navegador, enfileira eventos de navegação (`VISUALIZACAO_EVENTO`, `SELECAO_ASSENTO`, `INICIO_CHECKOUT`) de forma síncrona sem bloquear a interface, e envia os lotes para `POST /api/telemetria/navegacao` com `keepalive: true` quando o lote atinge o limite configurado, quando o temporizador de envio vence ou quando a página fica oculta (`visibilitychange` / `pagehide`). Quando houver usuário autenticado na sessão, o envio DEVE (MUST) incluir `Authorization: Bearer <token>`; sem sessão, DEVE (MUST) omitir o cabeçalho. Falhas de rede ou respostas de erro NÃO DEVEM (MUST NOT) lançar exceções nem atrasar a navegação.

#### Scenario: Envio agrupado em lote pelo temporizador
- **QUANDO** dois eventos de navegação são registrados dentro da janela do lote e o temporizador vence
- **ENTÃO** o SDK faz uma única requisição `POST /api/telemetria/navegacao` contendo o `sessaoId` e os dois eventos

#### Scenario: Envio imediato ao atingir o tamanho do lote
- **QUANDO** a fila atinge o tamanho máximo do lote
- **ENTÃO** o SDK envia o lote imediatamente sem aguardar o temporizador

#### Scenario: Envio ao sair da página com keepalive
- **QUANDO** há eventos na fila e o documento dispara `visibilitychange` para `hidden` ou `pagehide`
- **ENTÃO** o SDK envia o lote pendente usando `keepalive: true`

#### Scenario: Falha silenciosa sem atrasar a navegação
- **QUANDO** a chamada `POST /api/telemetria/navegacao` falha por erro de rede ou HTTP 503
- **ENTÃO** o SDK descarta o erro silenciosamente sem rejeitar promessas nem afetar a interface

### Requirement: Rastreamento da visualização de evento
A página de evento (`/eventos/:eventoId`) DEVE (MUST) registrar o evento `VISUALIZACAO_EVENTO` no SDK assim que o evento é carregado, sem atrasar a exibição dos dados.

#### Scenario: Visitante abre a página de um evento
- **QUANDO** o usuário abre `/eventos/<uuid>` e o detalhe do evento é carregado
- **ENTÃO** o SDK enfileira um evento `VISUALIZACAO_EVENTO` para aquele `eventoId`
