# Spec Delta

## MODIFIED Requirements

### Requirement: Consulta de cobrança
O simulador DEVE (MUST) responder `GET /api/simulador-pagamento/cobrancas/{transacaoId}` com os dados da cobrança, o estado (`PENDENTE`, `APROVADO`, `RECUSADO` ou `ESTORNADO`), o motivo da recusa, o instante do estorno e a situação do webhook (`webhookId`, tentativas, se foi entregue e o último status HTTP), e `404` para um identificador desconhecido.

#### Scenario: Cobrança existente
- **QUANDO** a consulta é feita logo após a criação, antes do webhook
- **ENTÃO** o simulador responde `200` com `estado` `PENDENTE` e nenhuma tentativa de webhook

#### Scenario: Cobrança inexistente
- **QUANDO** a consulta é feita com um `transacaoId` desconhecido
- **ENTÃO** o simulador responde `404` com o código `COBRANCA_NAO_ENCONTRADA`

#### Scenario: Cobrança estornada
- **QUANDO** a consulta é feita depois do estorno de uma cobrança aprovada
- **ENTÃO** o simulador responde `200` com `estado` `ESTORNADO` e o instante do estorno

### Requirement: Estado em memória e operação sem dependências
O simulador DEVE (MUST) subir sem banco e sem Keycloak, guardando cobranças, chaves e configuração só em memória, que um reinício descarta. A única variável obrigatória é `PAGAMENTO_WEBHOOK_SECRET`, com pelo menos 32 bytes; sem ela, ou com ela curta, o simulador não sobe. DEVE expor apenas `/actuator/health` do Actuator e escrever logs com o nome do serviço, sem registrar o número completo do cartão nem o segredo.

#### Scenario: Subida sem variáveis
- **QUANDO** o simulador sobe sem nenhuma variável de ambiente além de `PAGAMENTO_WEBHOOK_SECRET`
- **ENTÃO** `/actuator/health` responde `200` com `status` `UP`
- **E** `/actuator/env` responde `404`

#### Scenario: Subida sem o segredo
- **QUANDO** o simulador sobe sem `PAGAMENTO_WEBHOOK_SECRET`, ou com um valor de menos de 32 bytes
- **ENTÃO** a subida falha com uma mensagem que cita a variável

#### Scenario: Reinício descarta o estado
- **QUANDO** uma cobrança é criada e o simulador é reiniciado
- **ENTÃO** a consulta dessa cobrança responde `404`

#### Scenario: Logs sem o número do cartão
- **QUANDO** uma cobrança é criada com o cartão `4111111111111111`
- **ENTÃO** cada linha de log tem o nome do serviço `simulador-pagamento`
- **E** nenhuma linha contém o número completo do cartão

## ADDED Requirements

### Requirement: Assinatura do webhook
O simulador DEVE (MUST) enviar em toda entrega do webhook o cabeçalho `X-Webhook-Assinatura: sha256=<hex>`, com o HMAC-SHA256 dos bytes exatos do corpo calculado com `PAGAMENTO_WEBHOOK_SECRET`. Como o corpo é congelado, todas as entregas de uma cobrança levam a mesma assinatura.

#### Scenario: Webhook assinado
- **QUANDO** o webhook de uma cobrança aprovada é entregue
- **ENTÃO** o cabeçalho `X-Webhook-Assinatura` é `sha256=` seguido do HMAC-SHA256 em hexadecimal do corpo recebido, com o segredo configurado

#### Scenario: Reenvio com a mesma assinatura
- **QUANDO** o webhook é reenviado manualmente
- **ENTÃO** o corpo e a assinatura são iguais aos da primeira entrega

### Requirement: Estorno de cobrança aprovada
O simulador DEVE (MUST) expor `POST /api/simulador-pagamento/cobrancas/{transacaoId}/estornos`, com `Idempotency-Key` obrigatório, que leva uma cobrança `APROVADO` a `ESTORNADO` e responde `200` com `transacaoId`, `estado` e `estornadaEm`, sem webhook. Cobrança inexistente dá `404`; cobrança em outro estado dá `409` `COBRANCA_NAO_ESTORNAVEL`.

#### Scenario: Estorno de cobrança aprovada
- **QUANDO** o estorno de uma cobrança aprovada é pedido com uma chave nova
- **ENTÃO** o simulador responde `200` com `estado` `ESTORNADO`
- **E** nenhum webhook novo é enviado

#### Scenario: Estorno de cobrança recusada
- **QUANDO** o estorno de uma cobrança `RECUSADO` é pedido
- **ENTÃO** o simulador responde `409` com o código `COBRANCA_NAO_ESTORNAVEL`

#### Scenario: Estorno de cobrança inexistente
- **QUANDO** o estorno é pedido para um `transacaoId` desconhecido
- **ENTÃO** o simulador responde `404` com o código `COBRANCA_NAO_ENCONTRADA`

#### Scenario: Estorno sem a chave
- **QUANDO** o estorno é pedido sem `Idempotency-Key`
- **ENTÃO** o simulador responde `400` com o código `IDEMPOTENCY_KEY_AUSENTE`

### Requirement: Idempotency-Key no estorno
O simulador DEVE (MUST) tratar a `Idempotency-Key` do estorno com a semântica da criação de cobrança: a repetição com a mesma chave e a mesma cobrança devolve a resposta original com `Idempotent-Replayed: true`; a mesma chave para outra cobrança dá `422` `IDEMPOTENCY_KEY_REUSADA`; um erro não fica gravado na chave.

#### Scenario: Estorno repetido
- **QUANDO** o mesmo estorno é pedido duas vezes com a mesma chave
- **ENTÃO** as duas respostas são `200` com o mesmo `estornadaEm`
- **E** a segunda traz `Idempotent-Replayed: true`

#### Scenario: Mesma chave para outra cobrança
- **QUANDO** uma chave já usada no estorno de uma cobrança é usada no estorno de outra
- **ENTÃO** o simulador responde `422` com o código `IDEMPOTENCY_KEY_REUSADA`
