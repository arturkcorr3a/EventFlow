# simulador-pagamento Specification

## Purpose
Define o gateway de pagamento simulado do EventFlow (US-29): o sistema externo que recebe cobranças do Checkout, decide o resultado por cartão de teste ou por configuração e o confirma por webhook, para testar aprovação, recusa, lentidão e falha sem banco real.

## Requirements

### Requirement: Criação de cobrança
O simulador DEVE (MUST) aceitar `POST /api/simulador-pagamento/cobrancas` com `referencia` (texto de 1 a 100 caracteres), `valor` (maior que zero, até duas casas decimais), `numeroCartao` (12 a 19 dígitos) e `urlRetorno` (URL absoluta `http` ou `https`). Aceita, DEVE responder `202` com `transacaoId`, `referencia`, `valor`, `estado` `PENDENTE`, os quatro últimos dígitos do cartão e o cabeçalho `Location` da cobrança.

#### Scenario: Cobrança aceita
- **QUANDO** o Checkout envia uma cobrança válida com o cartão `4111111111111111` e um `Idempotency-Key`
- **ENTÃO** o simulador responde `202` com um `transacaoId` novo, `estado` `PENDENTE` e `cartaoFinal` `1111`
- **E** o cabeçalho `Location` aponta para `/api/simulador-pagamento/cobrancas/{transacaoId}`

#### Scenario: Campos inválidos
- **QUANDO** o Checkout envia uma cobrança com `valor` zero, `numeroCartao` com letras e `urlRetorno` relativa
- **ENTÃO** o simulador responde `400` com o código `COBRANCA_INVALIDA` e a lista dos campos inválidos
- **E** nenhuma cobrança é criada

#### Scenario: Corpo malformado
- **QUANDO** o Checkout envia um corpo que não é JSON válido
- **ENTÃO** o simulador responde `400` com o código `REQUISICAO_INVALIDA`

### Requirement: Resultado por cartão de teste
No modo padrão (`CARTAO`), o simulador DEVE (MUST) decidir o resultado pelo número do cartão: `4111111111111111` aprova; `4000000000000002` recusa com motivo `CARTAO_RECUSADO`; `4000000000009995` recusa com motivo `SALDO_INSUFICIENTE`; `4000000000000036` atrasa a resposta e depois aprova; `4000000000000119` responde erro. Qualquer outro número válido aprova.

#### Scenario: Cartão aprovado
- **QUANDO** uma cobrança é criada com o cartão `4111111111111111`
- **ENTÃO** a resposta é `202` e o webhook informa `estado` `APROVADO` sem motivo

#### Scenario: Cartão recusado
- **QUANDO** uma cobrança é criada com o cartão `4000000000000002`
- **ENTÃO** a resposta é `202` e o webhook informa `estado` `RECUSADO` com `motivo` `CARTAO_RECUSADO`

#### Scenario: Saldo insuficiente
- **QUANDO** uma cobrança é criada com o cartão `4000000000009995`
- **ENTÃO** o webhook informa `estado` `RECUSADO` com `motivo` `SALDO_INSUFICIENTE`

#### Scenario: Cartão de atraso
- **QUANDO** uma cobrança é criada com o cartão `4000000000000036` e o atraso de resposta configurado é de 300 ms
- **ENTÃO** a resposta `202` só chega depois de pelo menos 300 ms
- **E** o webhook informa `estado` `APROVADO`

#### Scenario: Cartão de erro
- **QUANDO** uma cobrança é criada com o cartão `4000000000000119`
- **ENTÃO** o simulador responde `500` com o código `FALHA_SIMULADA`
- **E** nenhuma cobrança é criada e nenhum webhook é enviado

#### Scenario: Cartão desconhecido
- **QUANDO** uma cobrança é criada com o cartão `5555555555554444`
- **ENTÃO** o webhook informa `estado` `APROVADO`

### Requirement: Configuração do comportamento
O simulador DEVE (MUST) expor a configuração em `GET`, `PUT` e `DELETE /api/simulador-pagamento/configuracao`, com `modo` (`CARTAO`, `APROVADO`, `RECUSADO`, `ATRASO` ou `ERRO`), `atrasoRespostaMs` e `atrasoWebhookMs`. Um modo diferente de `CARTAO` DEVE valer para qualquer cartão. Os valores iniciais vêm de variáveis de ambiente, e o `DELETE` os restaura.

#### Scenario: Modo forçado ignora o cartão
- **QUANDO** a configuração é alterada para o modo `ERRO` e uma cobrança é criada com o cartão `4111111111111111`
- **ENTÃO** o simulador responde `500` com o código `FALHA_SIMULADA`

#### Scenario: Modo recusado forçado
- **QUANDO** a configuração é alterada para o modo `RECUSADO` e uma cobrança é criada com o cartão `4111111111111111`
- **ENTÃO** o webhook informa `estado` `RECUSADO` com `motivo` `CARTAO_RECUSADO`

#### Scenario: Atraso configurável
- **QUANDO** a configuração é alterada para o modo `ATRASO` com `atrasoRespostaMs` 400
- **ENTÃO** toda cobrança nova só recebe a resposta `202` depois de pelo menos 400 ms

#### Scenario: Campos omitidos voltam ao padrão
- **QUANDO** um `PUT` informa só o `modo`
- **ENTÃO** `atrasoRespostaMs` e `atrasoWebhookMs` assumem os valores iniciais do ambiente
- **E** o `GET` devolve a configuração completa em vigor

#### Scenario: Configuração inválida
- **QUANDO** um `PUT` informa um `modo` desconhecido ou um atraso negativo ou acima de 120000 ms
- **ENTÃO** o simulador responde `400` com o código `CONFIGURACAO_INVALIDA`
- **E** a configuração em vigor não muda

#### Scenario: Restaurar a configuração inicial
- **QUANDO** um `DELETE` é enviado depois de alterar a configuração
- **ENTÃO** a configuração volta aos valores iniciais do ambiente

#### Scenario: Valores iniciais pelo ambiente
- **QUANDO** o simulador sobe com `SIMULATOR_MODE=RECUSADO` e `SIMULATOR_RESPONSE_DELAY_MS=2500`
- **ENTÃO** o `GET` da configuração informa o modo `RECUSADO` e `atrasoRespostaMs` 2500

### Requirement: Webhook assíncrono do resultado
Depois de responder `202`, e passado o `atrasoWebhookMs`, o simulador DEVE (MUST) enviar `POST` à `urlRetorno` com `webhookId`, `transacaoId`, `referencia`, `estado` (`APROVADO` ou `RECUSADO`), `motivo`, `valor` e `ocorridoEm`, e os cabeçalhos `X-Webhook-Id` e `X-Webhook-Tentativa`. A cobrança DEVE passar de `PENDENTE` ao estado final nesse envio.

#### Scenario: Webhook depois da resposta
- **QUANDO** uma cobrança é aprovada com `atrasoWebhookMs` 200
- **ENTÃO** o webhook chega à `urlRetorno` depois da resposta `202`
- **E** o corpo traz o mesmo `transacaoId` e a mesma `referencia` da cobrança
- **E** o cabeçalho `X-Webhook-Id` é igual ao `webhookId` do corpo e `X-Webhook-Tentativa` é `1`

#### Scenario: Estado final na consulta
- **QUANDO** o webhook de uma cobrança recusada foi enviado
- **ENTÃO** a consulta da cobrança informa `estado` `RECUSADO` e o `motivo`

### Requirement: Repetição do mesmo webhook
O simulador DEVE (MUST) repetir o webhook quando o destino não responde `2xx` no tempo limite, até o máximo de tentativas configurado, e DEVE reenviá-lo a pedido em `POST /api/simulador-pagamento/cobrancas/{transacaoId}/webhook/reenvios`. Toda repetição DEVE ter o mesmo `webhookId` e o mesmo corpo, mudando só `X-Webhook-Tentativa`.

#### Scenario: Nova tentativa automática
- **QUANDO** o destino responde `503` à primeira entrega e `200` à segunda
- **ENTÃO** o simulador entrega o webhook duas vezes, com o mesmo `webhookId` e corpo idêntico
- **E** `X-Webhook-Tentativa` vale `1` e depois `2`
- **E** não há terceira entrega

#### Scenario: Tentativas esgotadas
- **QUANDO** o destino responde `500` a todas as entregas e o máximo é de 3 tentativas
- **ENTÃO** o simulador para depois da terceira entrega
- **E** a consulta da cobrança informa 3 tentativas e o webhook como não entregue

#### Scenario: Reenvio manual
- **QUANDO** o webhook de uma cobrança já foi entregue e o reenvio é pedido
- **ENTÃO** o destino recebe de novo o mesmo corpo, com o mesmo `webhookId`
- **E** o simulador responde `200` com a tentativa e o status HTTP devolvido pelo destino

#### Scenario: Reenvio de cobrança ainda pendente
- **QUANDO** o reenvio é pedido antes do primeiro envio do webhook
- **ENTÃO** o simulador responde `409` com o código `COBRANCA_PENDENTE`

#### Scenario: Reenvio de cobrança inexistente
- **QUANDO** o reenvio é pedido para um `transacaoId` que não existe
- **ENTÃO** o simulador responde `404` com o código `COBRANCA_NAO_ENCONTRADA`

### Requirement: Idempotency-Key na criação de cobrança
O simulador DEVE (MUST) exigir o cabeçalho `Idempotency-Key` (1 a 255 caracteres) na criação de cobrança. Repetida com o mesmo corpo, DEVE devolver a resposta original com `Idempotent-Replayed: true`, sem criar cobrança nem webhook. Corpo diferente dá `422`; chave ainda em processamento dá `409`; um erro simulado não fica gravado na chave.

#### Scenario: Cabeçalho ausente
- **QUANDO** uma cobrança é enviada sem `Idempotency-Key`
- **ENTÃO** o simulador responde `400` com o código `IDEMPOTENCY_KEY_AUSENTE`

#### Scenario: Repetição com o mesmo corpo
- **QUANDO** a mesma cobrança é enviada duas vezes com a mesma `Idempotency-Key`
- **ENTÃO** as duas respostas são `202` com o mesmo `transacaoId`
- **E** a segunda traz o cabeçalho `Idempotent-Replayed: true`
- **E** a `urlRetorno` recebe um único webhook

#### Scenario: Mesma chave com corpo diferente
- **QUANDO** uma cobrança é enviada com uma `Idempotency-Key` já usada e outro `valor`
- **ENTÃO** o simulador responde `422` com o código `IDEMPOTENCY_KEY_REUSADA`

#### Scenario: Chave em processamento
- **QUANDO** uma cobrança com o cartão de atraso ainda não respondeu e a mesma requisição é reenviada com a mesma chave
- **ENTÃO** a segunda requisição recebe `409` com o código `IDEMPOTENCY_KEY_EM_PROCESSAMENTO`
- **E** depois que a primeira termina, a repetição devolve o mesmo `transacaoId`

#### Scenario: Nova tentativa depois de erro simulado
- **QUANDO** uma cobrança recebe `500` no modo `ERRO` e é reenviada com a mesma chave depois de voltar ao modo `CARTAO`
- **ENTÃO** a repetição é processada como nova e responde `202`

### Requirement: Consulta de cobrança
O simulador DEVE (MUST) responder `GET /api/simulador-pagamento/cobrancas/{transacaoId}` com os dados da cobrança, o estado (`PENDENTE`, `APROVADO` ou `RECUSADO`), o motivo da recusa e a situação do webhook (`webhookId`, tentativas, se foi entregue e o último status HTTP), e `404` para um identificador desconhecido.

#### Scenario: Cobrança existente
- **QUANDO** a consulta é feita logo após a criação, antes do webhook
- **ENTÃO** o simulador responde `200` com `estado` `PENDENTE` e nenhuma tentativa de webhook

#### Scenario: Cobrança inexistente
- **QUANDO** a consulta é feita com um `transacaoId` desconhecido
- **ENTÃO** o simulador responde `404` com o código `COBRANCA_NAO_ENCONTRADA`

### Requirement: Estado em memória e operação sem dependências
O simulador DEVE (MUST) subir sem banco, sem Keycloak e sem variável obrigatória, guardando cobranças, chaves e configuração só em memória, que um reinício descarta. DEVE expor apenas `/actuator/health` do Actuator e escrever logs em JSON com o nome do serviço, sem registrar o número completo do cartão.

#### Scenario: Subida sem variáveis
- **QUANDO** o simulador sobe sem nenhuma variável de ambiente definida
- **ENTÃO** `/actuator/health` responde `200` com `status` `UP`
- **E** `/actuator/env` responde `404`

#### Scenario: Reinício descarta o estado
- **QUANDO** uma cobrança é criada e o simulador é reiniciado
- **ENTÃO** a consulta dessa cobrança responde `404`

#### Scenario: Logs sem o número do cartão
- **QUANDO** uma cobrança é criada com o cartão `4111111111111111`
- **ENTÃO** cada linha de log é JSON com o nome do serviço `simulador-pagamento`
- **E** nenhuma linha contém o número completo do cartão
