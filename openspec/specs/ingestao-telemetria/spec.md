# ingestao-telemetria Specification

## Purpose

Define a ingestão de eventos de navegação e de domínio no serviço de Telemetria: API pública leve de coleta com resposta assíncrona `202` e publicação direta no Kafka (`telemetria.navegacao`), e consumidores idempotentes com retry exponencial e DLT para os tópicos de navegação e de domínio.

## Requirements

### Requirement: API de coleta de navegação
A Telemetria DEVE (MUST) expor `POST /api/telemetria/navegacao`, acessível sem token e também com JWT válido, aceitando um lote JSON com `sessaoId` (obrigatório, não vazio, até 128 caracteres) e `eventos` (lista de 1 a 50 itens, cada um com `eventoId` UUID, `tipo` em `VISUALIZACAO_EVENTO`, `SELECAO_ASSENTO` ou `INICIO_CHECKOUT`, `setorId` UUID obrigatório quando `tipo` é `SELECAO_ASSENTO` e `ocorridoEm` opcional). Requisições válidas DEVEM (MUST) responder `202 Accepted` sem gravar no banco antes do broker; requisições inválidas DEVEM (MUST) responder `400 Bad Request`. Quando houver JWT válido, `clienteId` DEVE (MUST) ser extraído do `sub` do token; sem token, `clienteId` DEVE (MUST) ser nulo.

#### Scenario: Coleta anônima em lote
- **QUANDO** um visitante sem token envia `POST /api/telemetria/navegacao` com `sessaoId` e dois eventos (`VISUALIZACAO_EVENTO` e `SELECAO_ASSENTO` com `setorId`)
- **ENTÃO** a Telemetria responde `202`
- **E** publica duas mensagens `navigation.recorded` no tópico `telemetria.navegacao` com a chave Kafka igual a `sessaoId`, `clienteId` nulo e o envelope comum

#### Scenario: Coleta autenticada preenche clienteId do JWT
- **QUANDO** um comprador autenticado envia `POST /api/telemetria/navegacao` com um evento `INICIO_CHECKOUT`
- **ENTÃO** a Telemetria responde `202`
- **E** a mensagem publicada traz `clienteId` igual ao `sub` do JWT

#### Scenario: Lote inválido rejeitado
- **QUANDO** a requisição tem `sessaoId` vazio, lista `eventos` vazia ou acima de 50 itens, `tipo` desconhecido ou `SELECAO_ASSENTO` sem `setorId`
- **ENTÃO** a Telemetria responde `400`
- **E** nenhuma mensagem é publicada no Kafka

### Requirement: Coleta não bloqueante tolerante a falha do Kafka
A API de coleta DEVE (MUST) publicar no Kafka com `acks=1` e sem outbox, e DEVE (MUST) responder `202 Accepted` mesmo quando o broker estiver indisponível, descartando o clique com registro de aviso em log para nunca atrasar a navegação do cliente.

#### Scenario: Kafka indisponível durante a coleta
- **QUANDO** o broker Kafka está inacessível e a SPA envia um lote válido para `POST /api/telemetria/navegacao`
- **ENTÃO** a Telemetria responde `202`
- **E** registra a falha em log sem falhar a requisição HTTP

### Requirement: Consumo idempotente de eventos de navegação e domínio
A Telemetria DEVE (MUST) consumir no grupo `telemetria`, com confirmação manual de offset, os cinco tópicos do contrato (`telemetria.navegacao`, `inventario.eventos`, `inventario.reservas`, `checkout.pedidos` e `emissao.ingressos`), tratando `navigation.recorded`, `event.published`, `reservation.created`, `reservation.expired`, `reservation.cancelled`, `order.paid` e `ticket.issued`. Cada mensagem tratada DEVE (MUST) gravar seu `eventId` em `evento_processado` na mesma transação ACID do efeito (`evento_navegacao` para `navigation.recorded`, upsert de `evento_ref` e `setor_ref` para `event.published`). Mensagens repetidas (mesmo `eventId`) DEVEM (MUST) ser descartadas sem duplicar registros e sem erro. Tipos não tratados no tópico (como `order.status-changed` em `checkout.pedidos`) DEVEM (MUST) ser ignorados sem erro e sem gravar em `evento_processado`.

#### Scenario: Evento de navegação persistido com idempotência
- **QUANDO** uma mensagem `navigation.recorded` válida chega em `telemetria.navegacao` e depois é entregue novamente com o mesmo `eventId`
- **ENTÃO** `evento_navegacao` e `evento_processado` contêm exatamente um registro para aquele `eventId`

#### Scenario: Evento publicado popula referências de evento e setores
- **QUANDO** uma mensagem `event.published` válida com dois setores chega em `inventario.eventos`
- **ENTÃO** `evento_ref` contém o evento, `setor_ref` contém os dois setores e `evento_processado` registra o `eventId`

#### Scenario: Eventos de reserva, pedido pago e ingresso emitido consumidos
- **QUANDO** chegam mensagens válidas `reservation.created` em `inventario.reservas`, `order.paid` em `checkout.pedidos` e `ticket.issued` em `emissao.ingressos`
- **ENTÃO** cada `eventId` é validado e registrado uma única vez em `evento_processado`

#### Scenario: Tipo não tratado ignorado
- **QUANDO** uma mensagem `order.status-changed` chega em `checkout.pedidos`
- **ENTÃO** o consumidor ignora a mensagem sem erro, sem enviar à DLT e sem gravar em `evento_processado`

### Requirement: Retentativa com backoff exponencial e DLT
Falhas transitórias no consumo DEVEM (MUST) ser retentadas 3 vezes com espera exponencial (1 s, 2 s e 4 s) antes de encaminhar a mensagem ao tópico `<tópico>.DLT` na mesma partição de origem. Mensagens com JSON inválido, envelope incompleto, `schemaVersion` não suportada ou payload inválido para um tipo tratado DEVEM (MUST) ir diretamente para `<tópico>.DLT` na mesma partição, sem retentativa.

#### Scenario: Mensagem inválida vai direto para a DLT
- **QUANDO** chega um JSON malformado ou um `order.paid` com `schemaVersion` desconhecida em `checkout.pedidos`
- **ENTÃO** a mensagem é encaminhada a `checkout.pedidos.DLT` na mesma partição sem bloquear o consumo das mensagens seguintes

#### Scenario: Falha transitória retentada e encaminhada à DLT
- **QUANDO** o processamento de uma mensagem falha repetidamente por erro transitório além das 3 retentativas
- **ENTÃO** o consumidor retenta 3 vezes e encaminha a mensagem para `<tópico>.DLT` na mesma partição

### Requirement: Variável obrigatória do Kafka
A Telemetria DEVE (MUST) tratar `KAFKA_BOOTSTRAP_SERVERS` como variável de ambiente obrigatória na subida, recusando iniciar e citando o nome da variável quando ausente.

#### Scenario: Subida sem KAFKA_BOOTSTRAP_SERVERS
- **QUANDO** o serviço de Telemetria inicia sem `KAFKA_BOOTSTRAP_SERVERS`
- **ENTÃO** a subida falha com mensagem que cita `KAFKA_BOOTSTRAP_SERVERS`
