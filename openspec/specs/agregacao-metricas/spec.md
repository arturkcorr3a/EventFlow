# agregacao-metricas Specification

## Purpose

Define a agregação contínua de métricas de vendas, receita, reservas, conversão e ocupação por setor em janelas de 1 minuto e no acumulado, com persistência histórica, idempotência sob reprocessamento e eventos fora de ordem, e publicação em tempo real via WebSocket.

## Requirements

### Requirement: Agregação em janelas de 1 minuto por event time
A Telemetria DEVE (MUST) agregar cada evento consumido na janela de 1 minuto correspondente ao seu carimbo de tempo truncado ao minuto UTC (`janela_inicio`): `navigation.recorded` do tipo `VISUALIZACAO_EVENTO` incrementa `visitas`; `reservation.created` incrementa `reservas_criadas`; `reservation.expired` incrementa `reservas_expiradas`; `reservation.cancelled` incrementa `reservas_canceladas`; `order.paid` incrementa `pedidos_pagos`, soma `valorTotal` em `receita` e incrementa `lugares_vendidos` por setor em `metrica_setor_janela`; e `ticket.issued` incrementa `ingressos_vendidos` pela quantidade de ingressos emitidos. Eventos de navegação `SELECAO_ASSENTO` e `INICIO_CHECKOUT` NÃO DEVEM (MUST NOT) incrementar `visitas`.

#### Scenario: Eventos de um mesmo minuto agregados na mesma janela
- **QUANDO** chegam duas visitas (`VISUALIZACAO_EVENTO`), uma reserva criada, um pedido pago de R$ 250,00 com dois itens no setor Pista e dois ingressos emitidos com carimbos dentro do mesmo minuto UTC
- **ENTÃO** a linha de `metrica_janela` daquele minuto tem `visitas = 2`, `reservas_criadas = 1`, `pedidos_pagos = 1`, `receita = 250.00` e `ingressos_vendidos = 2`
- **E** `metrica_setor_janela` tem `lugares_vendidos = 2` para o setor Pista naquele minuto

#### Scenario: Eventos fora de ordem caem na janela correta
- **QUANDO** chega primeiro um pagamento com `pagoEm` às `15:05:40Z` e depois uma visita atrasada com `ocorridoEm` às `15:02:15Z`
- **ENTÃO** o pagamento é agregado na janela `15:05:00Z` e a visita atrasada é agregada na janela `15:02:00Z`
- **E** a consulta histórica retorna ambas as janelas ordenadas por `janela_inicio`

### Requirement: Acumulado, conversão visita→compra e ocupação por setor
A Telemetria DEVE (MUST) calcular o acumulado de um evento somando suas janelas de `metrica_janela`, a taxa de conversão visita→compra como `pedidos_pagos / visitas` (zero quando `visitas == 0`) e a ocupação por setor como `lugares_vendidos` acumulados divididos por `setor_ref.capacidade` (zero quando capacidade não for positiva).

#### Scenario: Conversão e ocupação calculadas no acumulado
- **QUANDO** um evento tem setor Pista com capacidade 100, acumula 4 visitas em duas janelas distintas e 1 pedido pago com 2 lugares no setor Pista
- **ENTÃO** o acumulado retorna `visitas = 4`, `pedidos_pagos = 1`, `taxaConversao = 0.2500` e ocupação do setor Pista com `lugaresVendidos = 2`, `capacidade = 100` e `taxaOcupacao = 0.0200`

### Requirement: Reprocessamento idempotente sem duplicar totais
O incremento em `metrica_janela` e `metrica_setor_janela` DEVE (MUST) ocorrer na mesma transação ACID da gravação em `evento_processado`, de modo que reenviar uma mensagem com o mesmo `eventId` nunca duplique vendas, receita, reservas, visitas ou ocupação.

#### Scenario: Pagamento e visita duplicados não alteram totais
- **QUANDO** as mesmas mensagens `order.paid` e `navigation.recorded` são entregues duas vezes no Kafka com o mesmo `eventId`
- **ENTÃO** `pedidos_pagos`, `receita`, `visitas` e `lugares_vendidos` contabilizam cada evento exatamente uma vez

### Requirement: Publicação de atualizações em tempo real via WebSocket
Após o commit da transação que atualiza uma janela de métricas, a Telemetria DEVE (MUST) publicar a atualização (janela afetada e acumulado atualizado) para as sessões WebSocket conectadas ao evento em `/api/telemetria/organizador/eventos/{eventoId}/ws` (exigindo papel `ORGANIZADOR`). Transações desfeitas NÃO DEVEM (MUST NOT) emitir atualizações.

#### Scenario: Organizador conectado recebe atualização ao vivo
- **QUANDO** um Organizador abre conexão WebSocket em `/api/telemetria/organizador/eventos/{eventoId}/ws` e um evento `order.paid` daquele evento é consumido
- **ENTÃO** a sessão recebe uma mensagem JSON contendo o `eventoId`, a `janela` atualizada e o `acumulado` atualizado
