# pagamento-pedido Specification

## Purpose
Define o pagamento de um pedido reservado no Checkout (US-30): o início da cobrança no gateway de pagamento com tolerância a lentidão e falha, o resultado recebido por webhook autenticado e idempotente, os prazos que evitam vender assentos já liberados e o estorno da aprovação que chega tarde demais.

## Requirements

### Requirement: Início do pagamento
O Checkout DEVE (MUST) expor `POST /api/checkout/pedidos/{pedidoId}/pagamentos` com `{ "numeroCartao" }` ao dono do pedido. Com o pedido `RESERVADO` e o instante antes de `expiraEm` menos a margem de início (60 s por padrão), grava uma tentativa de pagamento `PENDENTE` com o `valorTotal` do pedido, leva o pedido a `AGUARDANDO` com o motivo `PAGAMENTO_INICIADO` e responde `202` com a tentativa.

#### Scenario: Pagamento iniciado
- **QUANDO** o dono de um pedido `RESERVADO`, dentro do prazo, inicia o pagamento com o cartão `4111111111111111` e o gateway aceita a cobrança
- **ENTÃO** o Checkout responde `202` com o id da tentativa, `estado` `PENDENTE`, o `valor` do pedido e o `transacaoId` do gateway
- **E** o pedido passa a `AGUARDANDO`, com a linha `RESERVADO`→`AGUARDANDO` aceita e motivo `PAGAMENTO_INICIADO` no histórico
- **E** a outbox ganha a mensagem `order.status-changed` dessa transição

### Requirement: Recusa do início do pagamento
O Checkout DEVE (MUST) recusar o início sem gravar tentativa nem transição quando: o pedido não existe ou é de outro cliente (`404` `PEDIDO_NAO_ENCONTRADO`); está `AGUARDANDO` (`409` `PAGAMENTO_EM_ANDAMENTO`); está `PAGO` ou `EXPIRADO` (`409` `PEDIDO_ENCERRADO`); falta menos que a margem de início para `expiraEm` (`409` `PRAZO_PAGAMENTO_ENCERRADO`); ou o número do cartão não tem de 12 a 19 dígitos (`400`).

#### Scenario: Pedido de outro cliente
- **QUANDO** um cliente inicia o pagamento do pedido de outro cliente
- **ENTÃO** o Checkout responde `404` e o pedido não muda

#### Scenario: Pagamento já em andamento
- **QUANDO** o dono inicia o pagamento de um pedido `AGUARDANDO`
- **ENTÃO** o Checkout responde `409` com o código `PAGAMENTO_EM_ANDAMENTO` e nenhuma tentativa nova é gravada

#### Scenario: Pedido expirado
- **QUANDO** o dono inicia o pagamento de um pedido `EXPIRADO`
- **ENTÃO** o Checkout responde `409` com o código `PEDIDO_ENCERRADO`

#### Scenario: Perto demais do fim do prazo
- **QUANDO** o dono inicia o pagamento de um pedido `RESERVADO` a 30 segundos de `expiraEm`
- **ENTÃO** o Checkout responde `409` com o código `PRAZO_PAGAMENTO_ENCERRADO`
- **E** o pedido continua `RESERVADO`, sem linha nova no histórico, e o gateway não é chamado

#### Scenario: Número de cartão inválido
- **QUANDO** o corpo traz `numeroCartao` com letras ou com menos de 12 dígitos
- **ENTÃO** o Checkout responde `400` e o gateway não é chamado

### Requirement: Cobrança no gateway
O Checkout DEVE (MUST) pedir a cobrança ao gateway depois de confirmar a transação que grava a tentativa, nunca dentro dela, com `Idempotency-Key` e `referencia` iguais ao id da tentativa, o `valor` do pedido e a URL interna do webhook como `urlRetorno`. O número do cartão vai só ao gateway: não é gravado nem registrado em log.

#### Scenario: Dados enviados ao gateway
- **QUANDO** um pagamento é iniciado
- **ENTÃO** o gateway recebe uma cobrança com `Idempotency-Key` e `referencia` iguais ao id da tentativa, o `valor` do pedido e a `urlRetorno` do webhook do Checkout
- **E** o número do cartão não aparece em nenhuma tabela do Checkout

### Requirement: Lentidão do gateway
O Checkout DEVE (MUST) limitar a espera pela resposta do gateway a um timeout configurável (3 s por padrão). Estourado o timeout, responde `202` com a tentativa `PENDENTE` sem `transacaoId`, mantém o pedido `AGUARDANDO` e aplica o resultado quando o webhook chegar.

#### Scenario: Gateway lento
- **QUANDO** o gateway demora mais que o timeout para responder à cobrança
- **ENTÃO** o Checkout responde `202` em pouco mais que o timeout, com a tentativa `PENDENTE`
- **E** o pedido continua `AGUARDANDO`

#### Scenario: Resultado depois do timeout
- **QUANDO** a cobrança estourou o timeout e depois chega o webhook `APROVADO` com a `referencia` da tentativa
- **ENTÃO** o pedido passa a `PAGO` e a tentativa a `APROVADO`, com o `transacaoId` do webhook

### Requirement: Circuit breaker do gateway
O Checkout DEVE (MUST) abrir um circuito depois de uma proporção configurável de falhas e timeouts nas últimas chamadas ao gateway. Com o circuito aberto, recusa o início com `503` `GATEWAY_PAGAMENTO_INDISPONIVEL`, sem gravar tentativa nem transição e sem chamar o gateway, e libera a `Idempotency-Key`. Passada a espera configurada, deixa passar chamadas de teste e fecha o circuito se elas derem certo.

#### Scenario: Circuito aberto
- **QUANDO** as últimas chamadas ao gateway falharam o bastante para abrir o circuito e o dono inicia o pagamento de um pedido `RESERVADO`
- **ENTÃO** o Checkout responde `503` com o código `GATEWAY_PAGAMENTO_INDISPONIVEL` sem chamar o gateway
- **E** o pedido continua `RESERVADO`, sem tentativa nova nem linha nova no histórico

#### Scenario: Circuito fecha depois da espera
- **QUANDO** o circuito está aberto, a espera configurada passa e o gateway volta a responder
- **ENTÃO** um novo início de pagamento com a mesma `Idempotency-Key` é processado e responde `202`

### Requirement: Erro do gateway
O Checkout DEVE (MUST) gravar a tentativa em `FALHA` e devolver o pedido de `AGUARDANDO` a `RESERVADO`, com o motivo `PAGAMENTO_FALHOU`, quando o gateway responde erro (`5xx` ou recusa da requisição) ou não pode ser contatado. A resposta é `502` `PAGAMENTO_FALHOU` (`503` `GATEWAY_PAGAMENTO_INDISPONIVEL` quando a cobrança nem chegou ao gateway), e a `Idempotency-Key` é liberada para nova tentativa.

#### Scenario: Gateway responde 500
- **QUANDO** o gateway responde `500` à cobrança
- **ENTÃO** o Checkout responde `502` com o código `PAGAMENTO_FALHOU`
- **E** a tentativa fica em `FALHA` e o pedido volta a `RESERVADO`, com as linhas `RESERVADO`→`AGUARDANDO` e `AGUARDANDO`→`RESERVADO` (motivo `PAGAMENTO_FALHOU`) aceitas no histórico

#### Scenario: Nova tentativa depois do erro
- **QUANDO** o gateway respondeu `500` e o cliente repete o pagamento com a mesma `Idempotency-Key` depois que o gateway volta
- **ENTÃO** o pagamento é processado como novo, responde `202` e grava uma segunda tentativa

### Requirement: Webhook autenticado por assinatura
O Checkout DEVE (MUST) receber o resultado em `POST /internal/webhooks/pagamentos`, fora de `/api/**` e sem token, e aceitar só chamadas com `X-Webhook-Assinatura: sha256=<hex>` igual ao HMAC-SHA256 dos bytes do corpo com o segredo compartilhado. Assinatura ausente ou diferente recebe `401`, sem efeito.

#### Scenario: Assinatura inválida
- **QUANDO** chega um webhook `APROVADO` com a assinatura calculada com outro segredo
- **ENTÃO** o Checkout responde `401`
- **E** o pedido e a tentativa não mudam e nada é gravado em `evento_processado`

#### Scenario: Sem assinatura
- **QUANDO** chega um webhook sem o cabeçalho `X-Webhook-Assinatura`
- **ENTÃO** o Checkout responde `401`

### Requirement: Webhook idempotente
O Checkout DEVE (MUST) gravar o `webhookId` em `evento_processado` (consumidor `checkout`, origem `webhook`) na mesma transação que aplica o resultado, e responder `200` sem efeito a um `webhookId` já processado. A tentativa é localizada pela `referencia` ou, sem ela, pelo `transacaoId`; um webhook de tentativa desconhecida é registrado e respondido com `200` sem efeito.

#### Scenario: Mesmo webhook entregue duas vezes
- **QUANDO** o mesmo webhook `APROVADO` (mesmo `webhookId`) chega duas vezes
- **ENTÃO** as duas entregas recebem `200`
- **E** o pedido tem uma única linha `AGUARDANDO`→`PAGO` e a outbox uma única mensagem `order.paid`
- **E** `evento_processado` tem uma única linha para esse `webhookId`

#### Scenario: Tentativa desconhecida
- **QUANDO** chega um webhook assinado cuja `referencia` e cujo `transacaoId` não são de nenhuma tentativa
- **ENTÃO** o Checkout responde `200` e nenhum pedido muda

### Requirement: Aprovação no prazo
O Checkout DEVE (MUST), ao receber o webhook `APROVADO` de uma tentativa `PENDENTE` cujo pedido está `AGUARDANDO`, até `expiraEm` menos a margem de confirmação (10 s por padrão), gravar a tentativa como `APROVADO`, levar o pedido a `PAGO` com o motivo `PAGAMENTO_APROVADO` e gravar `order.paid` na outbox, na mesma transação.

#### Scenario: Pagamento aprovado
- **QUANDO** chega o webhook `APROVADO` de um pedido `AGUARDANDO` dentro do prazo
- **ENTÃO** o Checkout responde `200`, o pedido passa a `PAGO` e a tentativa a `APROVADO`
- **E** a outbox ganha uma mensagem `order.paid` com `pagoEm` igual ao instante da transição

### Requirement: Recusa pelo gateway
O Checkout DEVE (MUST), ao receber o webhook `RECUSADO` de uma tentativa `PENDENTE`, gravar a tentativa como `RECUSADO` com o motivo informado e aplicar `PAGAMENTO_RECUSADO` ao pedido, que volta a `RESERVADO` se ainda estiver antes de `expiraEm`; o cliente pode então iniciar uma nova tentativa com outra `Idempotency-Key`.

#### Scenario: Recusa e nova tentativa
- **QUANDO** chega o webhook `RECUSADO` com motivo `CARTAO_RECUSADO` de um pedido `AGUARDANDO` dentro do prazo e o cliente inicia outro pagamento com uma chave nova
- **ENTÃO** depois do webhook o pedido está `RESERVADO` e a tentativa `RECUSADO` com o motivo `CARTAO_RECUSADO`
- **E** o novo início responde `202`, cria uma segunda tentativa e leva o pedido de novo a `AGUARDANDO`

### Requirement: Aprovação tardia é estornada
O Checkout DEVE (MUST) não marcar como pago um pedido cuja aprovação chega depois de `expiraEm` menos a margem de confirmação, ou com o pedido já `EXPIRADO`: grava `PAGAMENTO_APROVADO` rejeitado (`aceita = false`) no histórico e a tentativa como `ESTORNO_PENDENTE`, na mesma transação. A aprovação de uma tentativa já em `FALHA` também vai a `ESTORNO_PENDENTE`, sem mudar o pedido.

#### Scenario: Aprovação depois da margem
- **QUANDO** chega o webhook `APROVADO` de um pedido `AGUARDANDO` a 5 segundos de `expiraEm`
- **ENTÃO** o pedido continua `AGUARDANDO` e `historico_pedido` ganha a linha `AGUARDANDO`→`PAGO` com `aceita = false`
- **E** a tentativa fica `ESTORNO_PENDENTE` e nenhuma mensagem `order.paid` é gravada

#### Scenario: Aprovação de pedido expirado
- **QUANDO** chega o webhook `APROVADO` de um pedido que o consumo de `reservation.expired` já levou a `EXPIRADO`
- **ENTÃO** o pedido continua `EXPIRADO`, a linha `EXPIRADO`→`PAGO` rejeitada é gravada e a tentativa fica `ESTORNO_PENDENTE`

### Requirement: Estorno durável
O Checkout DEVE (MUST) pedir ao gateway, numa rotina agendada, o estorno de cada tentativa `ESTORNO_PENDENTE`, com uma `Idempotency-Key` estável derivada do id da tentativa, até o gateway confirmar; então grava a tentativa como `ESTORNADO`. Uma falha do gateway mantém a tentativa pendente para a próxima execução.

#### Scenario: Estorno concluído
- **QUANDO** a rotina de estorno roda com uma tentativa `ESTORNO_PENDENTE` e o gateway confirma o estorno
- **ENTÃO** o gateway recebeu o pedido de estorno do `transacaoId` da tentativa
- **E** a tentativa passa a `ESTORNADO`

#### Scenario: Gateway fora do ar no estorno
- **QUANDO** a rotina de estorno roda e o gateway responde `500`
- **ENTÃO** a tentativa continua `ESTORNO_PENDENTE`
- **E** na execução seguinte, com o gateway de volta, o estorno é pedido de novo com a mesma `Idempotency-Key` e a tentativa passa a `ESTORNADO`

### Requirement: Tentativas na consulta do pedido
O Checkout DEVE (MUST) incluir em `GET /api/checkout/pedidos/{pedidoId}` a lista das tentativas de pagamento do pedido, da mais antiga para a mais nova, com id, estado, valor, motivo da recusa e os instantes de início e de conclusão.

#### Scenario: Pedido com uma recusa e uma aprovação
- **QUANDO** o dono consulta um pedido com uma tentativa recusada e outra aprovada
- **ENTÃO** a resposta lista as duas tentativas, a primeira `RECUSADO` com o motivo e a segunda `APROVADO`
