# pedido-estados Specification

## Purpose
Define o pedido do Checkout: sua criação a partir de uma reserva ativa do Inventário, a máquina de estados que governa cada mudança, o histórico de transições aceitas e rejeitadas e os eventos de pedido gravados na outbox.

## Requirements

### Requirement: Estados do pedido
O Checkout DEVE (MUST) manter cada pedido em exatamente um dos estados `CRIADO`, `RESERVADO`, `AGUARDANDO`, `PAGO` e `EXPIRADO`. `PAGO` e `EXPIRADO` são finais: um pedido nesses estados não muda mais de estado.

#### Scenario: Pedido pago é final
- **QUANDO** se tenta aplicar qualquer motivo de transição a um pedido `PAGO`
- **ENTÃO** a transição é rejeitada e o pedido continua `PAGO`

#### Scenario: Pedido expirado é final
- **QUANDO** se tenta aplicar qualquer motivo de transição a um pedido `EXPIRADO`
- **ENTÃO** a transição é rejeitada e o pedido continua `EXPIRADO`

### Requirement: Transições permitidas
O Checkout DEVE (MUST) mudar o estado de um pedido só por um motivo de transição, que define o destino, e só a partir das origens permitidas: `RESERVA_CONFIRMADA` (`CRIADO`→`RESERVADO`), `PAGAMENTO_INICIADO` (`RESERVADO`→`AGUARDANDO`), `PAGAMENTO_APROVADO` (`AGUARDANDO`→`PAGO`), `RESERVA_EXPIRADA` (`RESERVADO` ou `AGUARDANDO`→`EXPIRADO`), `RESERVA_CANCELADA` (`RESERVADO` ou `AGUARDANDO`→`EXPIRADO`), `PAGAMENTO_RECUSADO` (`AGUARDANDO`→`RESERVADO`) e `PAGAMENTO_FALHOU` (`AGUARDANDO`→`RESERVADO`).

#### Scenario: Reserva confirmada
- **QUANDO** o motivo `RESERVA_CONFIRMADA` é aplicado a um pedido `CRIADO`
- **ENTÃO** o pedido passa a `RESERVADO`

#### Scenario: Pagamento iniciado
- **QUANDO** o motivo `PAGAMENTO_INICIADO` é aplicado a um pedido `RESERVADO`
- **ENTÃO** o pedido passa a `AGUARDANDO`

#### Scenario: Pagamento aprovado
- **QUANDO** o motivo `PAGAMENTO_APROVADO` é aplicado a um pedido `AGUARDANDO`
- **ENTÃO** o pedido passa a `PAGO`

#### Scenario: Prazo vencido com o pedido reservado
- **QUANDO** o motivo `RESERVA_EXPIRADA` é aplicado a um pedido `RESERVADO`
- **ENTÃO** o pedido passa a `EXPIRADO`

#### Scenario: Prazo vencido com o pagamento em andamento
- **QUANDO** o motivo `RESERVA_EXPIRADA` é aplicado a um pedido `AGUARDANDO`
- **ENTÃO** o pedido passa a `EXPIRADO`

#### Scenario: Reserva cancelada com o pedido reservado
- **QUANDO** o motivo `RESERVA_CANCELADA` é aplicado a um pedido `RESERVADO`
- **ENTÃO** o pedido passa a `EXPIRADO`

#### Scenario: Reserva cancelada com o pagamento em andamento
- **QUANDO** o motivo `RESERVA_CANCELADA` é aplicado a um pedido `AGUARDANDO`
- **ENTÃO** o pedido passa a `EXPIRADO`

#### Scenario: Pagamento recusado dentro do prazo
- **QUANDO** o motivo `PAGAMENTO_RECUSADO` é aplicado a um pedido `AGUARDANDO` antes de `expiraEm`
- **ENTÃO** o pedido volta a `RESERVADO`

#### Scenario: Falha do gateway dentro do prazo
- **QUANDO** o motivo `PAGAMENTO_FALHOU` é aplicado a um pedido `AGUARDANDO` antes de `expiraEm`
- **ENTÃO** o pedido volta a `RESERVADO`
- **E** a outbox ganha uma mensagem `order.status-changed` com `motivo` `PAGAMENTO_FALHOU`

### Requirement: Recusa de pagamento só dentro do prazo
O Checkout DEVE (MUST) rejeitar a volta de `AGUARDANDO` para `RESERVADO` por pagamento recusado (`PAGAMENTO_RECUSADO`) ou por falha do gateway (`PAGAMENTO_FALHOU`) quando o instante da transição for igual ou posterior a `expiraEm` do pedido; o pedido continua `AGUARDANDO` até a expiração.

#### Scenario: Recusa depois do prazo
- **QUANDO** o motivo `PAGAMENTO_RECUSADO` é aplicado a um pedido `AGUARDANDO` em um instante igual ou posterior a `expiraEm`
- **ENTÃO** a transição é rejeitada e o pedido continua `AGUARDANDO`

#### Scenario: Falha depois do prazo
- **QUANDO** o motivo `PAGAMENTO_FALHOU` é aplicado a um pedido `AGUARDANDO` em um instante igual ou posterior a `expiraEm`
- **ENTÃO** a transição é rejeitada e o pedido continua `AGUARDANDO`

### Requirement: Transição rejeitada é registrada
O Checkout DEVE (MUST) registrar toda transição rejeitada em `historico_pedido` com `aceita = false`, o estado atual como origem, o destino pedido, o motivo e o instante, e escrever uma linha de log de aviso. A rejeição não muda o estado nem a versão do pedido e não grava mensagem na outbox.

#### Scenario: Transição não permitida
- **QUANDO** o motivo `PAGAMENTO_APROVADO` é aplicado a um pedido `RESERVADO`
- **ENTÃO** a transição é rejeitada e o pedido continua `RESERVADO`
- **E** `historico_pedido` ganha uma linha `RESERVADO`→`PAGO` com `aceita = false` e motivo `PAGAMENTO_APROVADO`
- **E** nenhuma mensagem nova é gravada na outbox

#### Scenario: Pagamento aprovado depois da expiração
- **QUANDO** o motivo `PAGAMENTO_APROVADO` é aplicado a um pedido `EXPIRADO`
- **ENTÃO** a transição é rejeitada, gravada com `aceita = false` e registrada em log
- **E** o pedido continua `EXPIRADO`

### Requirement: Histórico de transições aceitas
O Checkout DEVE (MUST) gravar cada transição aceita em `historico_pedido`, na mesma transação da mudança de estado, com origem, destino, `aceita = true`, motivo e data e hora (`ocorrido_em`, UTC).

#### Scenario: Ciclo com recusa e aprovação
- **QUANDO** um pedido passa por `RESERVADO`→`AGUARDANDO`, `AGUARDANDO`→`RESERVADO` (recusa), `RESERVADO`→`AGUARDANDO` e `AGUARDANDO`→`PAGO`
- **ENTÃO** `historico_pedido` tem, na ordem de `ocorrido_em`, uma linha aceita para cada transição, além da `CRIADO`→`RESERVADO` da criação

### Requirement: Evento de mudança de estado na outbox
O Checkout DEVE (MUST) gravar na outbox, na mesma transação de cada transição aceita para destino diferente de `PAGO`, uma mensagem `order.status-changed` com agregado `PEDIDO`, o id do pedido como agregado e o payload da seção 5.3 da estrutura de mensageria: `pedidoId`, `reservaId`, `eventoId`, `clienteId`, `estadoOrigem`, `estadoDestino` e `motivo`.

#### Scenario: Recusa publica mudança de estado
- **QUANDO** um pagamento é recusado dentro do prazo
- **ENTÃO** a outbox ganha uma mensagem `order.status-changed` com `estadoOrigem` `AGUARDANDO`, `estadoDestino` `RESERVADO` e `motivo` `PAGAMENTO_RECUSADO`

#### Scenario: Expiração publica mudança de estado
- **QUANDO** um pedido `RESERVADO` expira
- **ENTÃO** a outbox ganha uma mensagem `order.status-changed` com `estadoDestino` `EXPIRADO` e `motivo` `RESERVA_EXPIRADA`

#### Scenario: Cancelamento da reserva publica mudança de estado
- **QUANDO** a reserva de um pedido `RESERVADO` é cancelada
- **ENTÃO** a outbox ganha uma mensagem `order.status-changed` com `estadoDestino` `EXPIRADO` e `motivo` `RESERVA_CANCELADA`

### Requirement: Pedido pago na outbox
O Checkout DEVE (MUST) gravar na outbox, na mesma transação da transição para `PAGO` e no lugar de `order.status-changed`, uma mensagem `order.paid` com agregado `PEDIDO` e o payload da seção 5.4: ids do pedido, reserva, evento e cliente, cópias do evento e do cliente, `valorTotal`, `pagoEm` e os itens com setor, assento e preço.

#### Scenario: Aprovação publica pedido pago
- **QUANDO** um pedido `AGUARDANDO` recebe `PAGAMENTO_APROVADO`
- **ENTÃO** a outbox ganha uma mensagem `order.paid` com `pagoEm` igual ao instante da transição, `clienteEmail`, `eventoNome` e um item por lugar do pedido
- **E** nenhuma mensagem `order.status-changed` é gravada para essa transição

### Requirement: Transições concorrentes
O Checkout DEVE (MUST) aplicar as transições de um mesmo pedido uma de cada vez: duas transições simultâneas nunca partem do mesmo estado lido, e a segunda é avaliada sobre o estado deixado pela primeira.

#### Scenario: Aprovação e expiração simultâneas
- **QUANDO** `PAGAMENTO_APROVADO` e `RESERVA_EXPIRADA` são aplicados ao mesmo tempo a um pedido `AGUARDANDO`
- **ENTÃO** exatamente uma das duas é aceita e o pedido termina em `PAGO` ou `EXPIRADO`
- **E** a outra é gravada em `historico_pedido` com `aceita = false`

### Requirement: Criação do pedido a partir de uma reserva
O Checkout DEVE (MUST) expor `POST /api/checkout/pedidos` com `{ "reservaId" }`. Com a reserva do usuário do token `ATIVA` e no prazo no Inventário, cria o pedido com as cópias de cliente, evento, setores, preços e `expiraEm`, leva-o de `CRIADO` a `RESERVADO` e responde `201` com `Location` e o pedido.

#### Scenario: Pedido criado de uma reserva ativa
- **QUANDO** um cliente autenticado envia o id de uma reserva sua, `ATIVA` e no prazo
- **ENTÃO** o Checkout responde `201` com o pedido `RESERVADO`, `valorTotal` igual à soma dos itens, `expiraEm` igual ao da reserva e um item por lugar
- **E** `historico_pedido` tem a linha `CRIADO`→`RESERVADO` aceita com motivo `RESERVA_CONFIRMADA`
- **E** a outbox tem a mensagem `order.status-changed` dessa transição

#### Scenario: Cópias para a Emissão
- **QUANDO** um pedido é criado
- **ENTÃO** ele guarda o nome e o e-mail do cliente do token, o nome, a data e o local do evento e o nome do setor de cada item, lidos do Inventário na criação

### Requirement: Recusa da criação do pedido
O Checkout DEVE (MUST) recusar a criação sem gravar nada quando: o corpo não tiver `reservaId` válido (`400`); a reserva não existir (`404`); for de outro usuário (`403`); não estiver `ATIVA` ou estiver vencida (`409` `RESERVA_INDISPONIVEL`); já houver pedido para ela (`409` `PEDIDO_JA_EXISTE`); ou o Inventário não responder (`503`).

#### Scenario: Reserva inexistente
- **QUANDO** um cliente envia um `reservaId` que o Inventário não conhece
- **ENTÃO** o Checkout responde `404` e nenhum pedido é criado

#### Scenario: Reserva de outro usuário
- **QUANDO** um cliente envia o id de uma reserva de outro usuário
- **ENTÃO** o Checkout responde `403` e nenhum pedido é criado

#### Scenario: Reserva expirada ou cancelada
- **QUANDO** a reserva informada está `EXPIRADA`, `CANCELADA` ou `CONFIRMADA`, ou já passou de `expiraEm`
- **ENTÃO** o Checkout responde `409` com o código `RESERVA_INDISPONIVEL` e nenhum pedido é criado

#### Scenario: Segundo pedido para a mesma reserva
- **QUANDO** já existe um pedido para a reserva informada
- **ENTÃO** o Checkout responde `409` com o código `PEDIDO_JA_EXISTE` e não cria outro pedido

#### Scenario: Inventário fora do ar
- **QUANDO** o Inventário não responde ou responde com erro de servidor
- **ENTÃO** o Checkout responde `503` e nenhum pedido é criado

#### Scenario: Corpo sem reserva
- **QUANDO** o corpo da requisição não traz `reservaId` ou traz um valor que não é UUID
- **ENTÃO** o Checkout responde `400`

#### Scenario: Sem token
- **QUANDO** a requisição não traz access token válido
- **ENTÃO** o Checkout responde `401`

### Requirement: Consulta do pedido
O Checkout DEVE (MUST) expor `GET /api/checkout/pedidos/{pedidoId}`, que devolve ao dono o estado atual, `expiraEm`, `valorTotal`, os itens e as transições aceitas em ordem de data e hora. Para pedido inexistente ou de outro usuário, responde `404`.

#### Scenario: Dono consulta o pedido
- **QUANDO** o dono consulta um pedido que passou por `CRIADO`→`RESERVADO` e `RESERVADO`→`AGUARDANDO`
- **ENTÃO** o Checkout responde `200` com o estado `AGUARDANDO` e as duas transições no histórico

#### Scenario: Pedido de outro usuário
- **QUANDO** um cliente consulta o pedido de outro usuário
- **ENTÃO** o Checkout responde `404`

#### Scenario: Pedido inexistente
- **QUANDO** um cliente consulta um id que não é de nenhum pedido
- **ENTÃO** o Checkout responde `404`

### Requirement: Aprovação só até a margem de confirmação
O Checkout DEVE (MUST) rejeitar `PAGAMENTO_APROVADO` aplicado a um pedido `AGUARDANDO` quando o instante for posterior a `expiraEm` menos a margem de confirmação (10 s por padrão no fluxo de pagamento; zero quando nenhuma margem é informada), gravando a rejeição no histórico com `aceita = false`; o pedido continua `AGUARDANDO`.

#### Scenario: Aprovação dentro da margem
- **QUANDO** `PAGAMENTO_APROVADO` é aplicado com margem de 10 s a um pedido `AGUARDANDO` exatamente 10 s antes de `expiraEm`
- **ENTÃO** o pedido passa a `PAGO`

#### Scenario: Aprovação depois da margem
- **QUANDO** `PAGAMENTO_APROVADO` é aplicado com margem de 10 s a um pedido `AGUARDANDO` 9 s antes de `expiraEm`
- **ENTÃO** a transição é rejeitada, gravada com `aceita = false`, e o pedido continua `AGUARDANDO`

#### Scenario: Aprovação depois do prazo sem margem
- **QUANDO** `PAGAMENTO_APROVADO` é aplicado sem margem a um pedido `AGUARDANDO` depois de `expiraEm`
- **ENTÃO** a transição é rejeitada e o pedido continua `AGUARDANDO`
