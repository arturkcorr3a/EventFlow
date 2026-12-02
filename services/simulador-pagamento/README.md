# Simulador de gateway de pagamento

Gateway de pagamento simulado e configurável (US-29). Na [arquitetura C4](../../docs/arquitetura-c4.md) ele é o **Gateway Bancário / Financeiro**, um sistema externo: recebe cobranças do Checkout, decide o resultado por cartão de teste ou por configuração e confirma o resultado por webhook. Serve para testar aprovação, recusa, lentidão e falha sem banco real.

- Porta 8086, prefixo `/api/simulador-pagamento`.
- Sem banco, sem JWT e sem rota no API Gateway: o Checkout o chama direto pela rede interna (`http://simulador-pagamento:8086` no Compose, variável `PAGAMENTO_GATEWAY_URL` do Checkout, US-30), e o webhook volta pela mesma rede para `http://checkout:8083/internal/webhooks/pagamentos`.
- O webhook é assinado com HMAC-SHA256 (`X-Webhook-Assinatura`) com o segredo `PAGAMENTO_WEBHOOK_SECRET`, compartilhado com o Checkout e obrigatório na subida (US-30).
- Estado em memória: cobranças, chaves de idempotência e configuração somem num reinício.
- Ferramenta de desenvolvimento e teste; não há autenticação nas chamadas ao simulador.

Decisões no [`design.md`](../../openspec/changes/archive/2026-12-01-us-29-simulador-gateway-pagamento/design.md) da mudança arquivada da US-29 (o estorno e a assinatura vieram com a US-30, design D3 e D5); requisitos na spec [`simulador-pagamento`](../../openspec/specs/simulador-pagamento/spec.md).

## Contrato

### Visão geral

```mermaid
sequenceDiagram
    participant CHK as Checkout
    participant SIM as Simulador
    CHK->>SIM: POST /cobrancas (Idempotency-Key, urlRetorno)
    SIM-->>CHK: 202 {transacaoId, estado: PENDENTE}
    Note over SIM: espera atrasoWebhookMs
    SIM->>CHK: POST urlRetorno {webhookId, estado: APROVADO | RECUSADO}
    CHK-->>SIM: 2xx (senão, nova tentativa)
```

### Criar cobrança

`POST /api/simulador-pagamento/cobrancas`

| Cabeçalho | Obrigatório | Uso |
|---|---|---|
| `Idempotency-Key` | Sim | 1 a 255 caracteres. Sugestão para a US-30: o `PAGAMENTO.id` da tentativa |
| `Content-Type` | Sim | `application/json` |

| Campo do corpo | Tipo | Regra |
|---|---|---|
| `referencia` | texto | 1 a 100 caracteres; volta igual no webhook (sugestão: o `PAGAMENTO.id`) |
| `valor` | número | maior que zero, até duas casas decimais |
| `numeroCartao` | texto | 12 a 19 dígitos, sem espaços; decide o resultado (tabela abaixo) |
| `urlRetorno` | texto | URL absoluta `http` ou `https` que recebe o webhook |

Resposta `202 Accepted`, com `Location: /api/simulador-pagamento/cobrancas/{transacaoId}`:

```json
{
  "transacaoId": "8c44ddd0-57b7-46a4-931d-ddf3706ee2c1",
  "referencia": "pag-1",
  "valor": 150.00,
  "estado": "PENDENTE",
  "cartaoFinal": "1111",
  "criadaEm": "2026-12-02T01:35:55.570916875Z"
}
```

O `transacaoId` é o `gateway_transacao_id` do [modelo de dados](../../docs/modelo-dados-conceitual.md). O resultado (aprovado ou recusado) nunca vem nessa resposta: vem no webhook.

### Cartões de teste

| Número | Cenário | Resposta à criação | Webhook |
|---|---|---|---|
| `4111111111111111` | aprovado | `202` | `APROVADO` |
| `4000000000000002` | recusado | `202` | `RECUSADO`, motivo `CARTAO_RECUSADO` |
| `4000000000009995` | saldo insuficiente | `202` | `RECUSADO`, motivo `SALDO_INSUFICIENTE` |
| `4000000000000036` | atraso | `202` só depois de `atrasoRespostaMs` (padrão 10 s) | `APROVADO` |
| `4000000000000119` | erro | `500` `FALHA_SIMULADA`; nenhuma cobrança | nenhum |
| qualquer outro válido | aprovado | `202` | `APROVADO` |

O número completo do cartão não é guardado nem registrado em log; só os quatro últimos dígitos (`cartaoFinal`).

### Configuração

`GET`, `PUT` e `DELETE /api/simulador-pagamento/configuracao`

```json
{ "modo": "CARTAO", "atrasoRespostaMs": 10000, "atrasoWebhookMs": 1000 }
```

| Campo | Valores | Efeito |
|---|---|---|
| `modo` | `CARTAO` (padrão), `APROVADO`, `RECUSADO`, `ATRASO`, `ERRO` | `CARTAO` usa a tabela de cartões; os outros valem para **qualquer** cartão (`RECUSADO` recusa com `CARTAO_RECUSADO`) |
| `atrasoRespostaMs` | 0 a 120000 | atraso da resposta no cenário de atraso |
| `atrasoWebhookMs` | 0 a 120000 | tempo entre a resposta `202` e o primeiro envio do webhook |

- `PUT` substitui a configuração; campo omitido volta ao valor inicial (das variáveis de ambiente). Valor inválido dá `400` `CONFIGURACAO_INVALIDA` e nada muda.
- `DELETE` restaura os valores iniciais. Todos respondem `200` com a configuração em vigor.
- A configuração é global: um teste que a altera deve restaurá-la com `DELETE` ao terminar.

Para testar timeout e circuit breaker na US-30: `PUT {"modo": "ATRASO", "atrasoRespostaMs": 5000}` faz toda cobrança demorar 5 s; `PUT {"modo": "ERRO"}` faz toda cobrança falhar com `500`; `DELETE` volta ao normal (o circuito deve fechar).

### Webhook

Depois de `atrasoWebhookMs`, o simulador conclui a cobrança (sai de `PENDENTE`) e envia `POST` à `urlRetorno`:

| Cabeçalho | Valor |
|---|---|
| `Content-Type` | `application/json` |
| `X-Webhook-Id` | igual ao `webhookId` do corpo |
| `X-Webhook-Tentativa` | número da entrega, a partir de 1 (automáticas e manuais somadas) |
| `X-Webhook-Assinatura` | `sha256=<hex>`: HMAC-SHA256 dos bytes exatos do corpo com `PAGAMENTO_WEBHOOK_SECRET`. Igual em todas as entregas, porque o corpo é congelado |

```json
{
  "webhookId": "6a54b105-5420-4c62-a1e6-61513170f88e",
  "transacaoId": "8c44ddd0-57b7-46a4-931d-ddf3706ee2c1",
  "referencia": "pag-1",
  "estado": "RECUSADO",
  "motivo": "CARTAO_RECUSADO",
  "valor": 150.00,
  "ocorridoEm": "2026-12-02T01:35:56.572185618Z"
}
```

- `estado` é `APROVADO` ou `RECUSADO`; `motivo` é `null` na aprovação. Não existe webhook de `FALHA`: a falha é a resposta `500` (ou o timeout) da criação, e quem grava `PAGAMENTO` em `FALHA` é o Checkout.
- **O `webhookId` e o corpo são idênticos em todas as repetições** (o corpo é congelado no primeiro envio). O Checkout grava o `webhookId` em `EVENTO_PROCESSADO` para dar efeito único ao webhook repetido; só o cabeçalho `X-Webhook-Tentativa` muda.
- Para conferir a assinatura, o destino recalcula o HMAC sobre os bytes recebidos (antes de interpretar o JSON) e compara em tempo constante. O Checkout responde `401` a uma assinatura ausente ou diferente, e o simulador trata isso como falha de entrega.
- O destino deve responder `2xx`. Outra resposta, conexão recusada ou mais de `SIMULATOR_WEBHOOK_TIMEOUT_MS` sem resposta contam como falha.

### Repetição do webhook

- **Automática:** a cada falha, nova entrega após `SIMULATOR_WEBHOOK_RETRY_INTERVAL_MS` (padrão 2 s), até `SIMULATOR_WEBHOOK_MAX_ATTEMPTS` (padrão 5) entregas automáticas. Para na primeira resposta `2xx`.
- **Manual:** `POST /api/simulador-pagamento/cobrancas/{transacaoId}/webhook/reenvios` entrega o mesmo webhook uma vez, na hora, e responde `200`:

  ```json
  { "webhookId": "6a54b105-...", "tentativa": 2, "statusHttp": 200, "entregue": true }
  ```

  `statusHttp` é `null` quando o destino não respondeu. Antes do primeiro envio responde `409` `COBRANCA_PENDENTE`; para cobrança desconhecida, `404` `COBRANCA_NAO_ENCONTRADA`. É o jeito de testar o consumidor idempotente do Checkout com um webhook duplicado.

### Estorno

`POST /api/simulador-pagamento/cobrancas/{transacaoId}/estornos`, cabeçalho `Idempotency-Key` obrigatório, sem corpo (US-30). Leva uma cobrança `APROVADO` a `ESTORNADO` e responde `200`, sem webhook:

```json
{ "transacaoId": "8c44ddd0-57b7-46a4-931d-ddf3706ee2c1", "estado": "ESTORNADO", "estornadaEm": "2026-12-02T01:40:12.101Z" }
```

| Situação | Resposta |
|---|---|
| Cobrança `APROVADO` e chave nova | `200`, cobrança `ESTORNADO` |
| Mesma chave e mesma cobrança | `200` com o corpo original e `Idempotent-Replayed: true` |
| Mesma chave para outra cobrança | `422` `IDEMPOTENCY_KEY_REUSADA` |
| Chave ainda em processamento | `409` `IDEMPOTENCY_KEY_EM_PROCESSAMENTO` |
| Cobrança `PENDENTE`, `RECUSADO` ou já `ESTORNADO` | `409` `COBRANCA_NAO_ESTORNAVEL`; o erro não fica gravado na chave |
| `transacaoId` desconhecido | `404` `COBRANCA_NAO_ENCONTRADA` |
| Sem a chave | `400` `IDEMPOTENCY_KEY_AUSENTE` |

As chaves do estorno são independentes das da criação. O Checkout usa a chave estável `estorno-<id do pagamento>` e repete o pedido até receber `200`. O reenvio manual do webhook de uma cobrança estornada continua mandando a aprovação original.

### Idempotency-Key

| Situação | Resposta |
|---|---|
| Cabeçalho ausente ou em branco | `400` `IDEMPOTENCY_KEY_AUSENTE` |
| Mais de 255 caracteres | `400` `IDEMPOTENCY_KEY_INVALIDA` |
| Chave nova | processa normalmente |
| Mesma chave e mesmo corpo, já concluída | `202` com o corpo original e `Idempotent-Replayed: true`; nenhuma cobrança nem webhook novo, mesmo que o modo tenha mudado |
| Mesma chave e mesmo corpo, ainda em processamento (por exemplo, no cartão de atraso) | `409` `IDEMPOTENCY_KEY_EM_PROCESSAMENTO` |
| Mesma chave com outro corpo | `422` `IDEMPOTENCY_KEY_REUSADA` |
| Chave cuja tentativa anterior deu `500` simulado ou `400` | processa como nova (a chave não guarda erro) |

"Mesmo corpo" compara `referencia`, `valor` (sem zeros à direita: `150` e `150.00` são iguais), `numeroCartao` e `urlRetorno`.

Caso típico da US-30: o Checkout estoura o timeout no cartão de atraso e repete com a mesma chave. Enquanto a primeira chamada não termina, recebe `409`; depois, `202` com o mesmo `transacaoId`, sem cobrança duplicada.

### Consultar cobrança

`GET /api/simulador-pagamento/cobrancas/{transacaoId}` responde `200` (ou `404` `COBRANCA_NAO_ENCONTRADA`):

```json
{
  "transacaoId": "8c44ddd0-57b7-46a4-931d-ddf3706ee2c1",
  "referencia": "pag-1",
  "valor": 150.00,
  "estado": "APROVADO",
  "motivo": null,
  "cartaoFinal": "1111",
  "urlRetorno": "http://checkout:8083/internal/webhooks/pagamentos",
  "criadaEm": "2026-12-02T01:35:55.570916875Z",
  "concluidaEm": "2026-12-02T01:35:56.572185618Z",
  "estornadaEm": null,
  "webhook": { "webhookId": "6a54b105-...", "tentativas": 1, "entregue": true, "ultimoStatusHttp": 200 }
}
```

`estado` é `PENDENTE` até o primeiro envio do webhook e `ESTORNADO` depois de um estorno, com `estornadaEm` preenchido.

### Erros

Corpo `{"codigo", "mensagem", "campos"?}`, como nos outros serviços:

| Status | `codigo` | Quando |
|---|---|---|
| `400` | `COBRANCA_INVALIDA` | campos inválidos; `campos` lista quais |
| `400` | `REQUISICAO_INVALIDA` | JSON malformado ou identificador que não é UUID |
| `400` | `CONFIGURACAO_INVALIDA` | modo desconhecido ou atraso fora de 0 a 120000 |
| `400` | `IDEMPOTENCY_KEY_AUSENTE`, `IDEMPOTENCY_KEY_INVALIDA` | cabeçalho ausente ou longo demais |
| `404` | `COBRANCA_NAO_ENCONTRADA` | `transacaoId` desconhecido (ou simulador reiniciado) |
| `409` | `IDEMPOTENCY_KEY_EM_PROCESSAMENTO`, `COBRANCA_PENDENTE`, `COBRANCA_NAO_ESTORNAVEL` | chave em uso; reenvio antes do primeiro webhook; estorno de cobrança que não está aprovada |
| `422` | `IDEMPOTENCY_KEY_REUSADA` | chave usada com outro corpo |
| `500` | `FALHA_SIMULADA` | cartão de erro ou modo `ERRO` |

## Exemplos

Com o ambiente de pé (`docker compose up -d --wait`), do host. O webhook vai para a `urlRetorno`; para vê-lo chegar, use o próprio Checkout (rota interna da US-30, que confere a assinatura) ou um receptor qualquer na rede do Compose. Sem receptor, o simulador registra as falhas e tenta de novo, sem afetar o resto.

```bash
B=http://localhost:8086/api/simulador-pagamento
R=http://checkout:8083/internal/webhooks/pagamentos   # URL de retorno (webhook do Checkout, US-30)
cobranca() { printf '{"referencia":"%s","valor":150.00,"numeroCartao":"%s","urlRetorno":"%s"}' "$1" "$2" "$R"; }

# Aprovação
curl -i -X POST $B/cobrancas -H 'Content-Type: application/json' -H 'Idempotency-Key: k-1' \
  -d "$(cobranca pag-1 4111111111111111)"

# Recusa (webhook RECUSADO / CARTAO_RECUSADO)
curl -X POST $B/cobrancas -H 'Content-Type: application/json' -H 'Idempotency-Key: k-2' \
  -d "$(cobranca pag-2 4000000000000002)"

# Atraso: a resposta leva atrasoRespostaMs (aqui, 3 s)
curl -X PUT $B/configuracao -H 'Content-Type: application/json' -d '{"atrasoRespostaMs": 3000}'
curl -w '\n%{http_code} em %{time_total}s\n' -X POST $B/cobrancas -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: k-3' -d "$(cobranca pag-3 4000000000000036)"

# Erro: 500 FALHA_SIMULADA
curl -i -X POST $B/cobrancas -H 'Content-Type: application/json' -H 'Idempotency-Key: k-4' \
  -d "$(cobranca pag-4 4000000000000119)"

# Erro para qualquer cartão (circuit breaker) e volta ao normal
curl -X PUT $B/configuracao -H 'Content-Type: application/json' -d '{"modo": "ERRO"}'
curl -X DELETE $B/configuracao

# Idempotência: repetir a aprovação devolve o mesmo transacaoId com Idempotent-Replayed: true
curl -i -X POST $B/cobrancas -H 'Content-Type: application/json' -H 'Idempotency-Key: k-1' \
  -d "$(cobranca pag-1 4111111111111111)"

# Consulta e repetição manual do mesmo webhook
T=<transacaoId>
curl $B/cobrancas/$T
curl -X POST $B/cobrancas/$T/webhook/reenvios

# Estorno de uma cobrança aprovada (repetir com a mesma chave devolve a mesma resposta)
curl -i -X POST $B/cobrancas/$T/estornos -H 'Idempotency-Key: estorno-1'
```

## Configuração

Só `PAGAMENTO_WEBHOOK_SECRET` é obrigatória; as demais têm padrão. Valores de exemplo em [`.env.example`](.env.example).

| Variável | Padrão | Uso |
|---|---|---|
| `PAGAMENTO_WEBHOOK_SECRET` | — (obrigatória) | Segredo do HMAC-SHA256 que assina o webhook, com pelo menos 32 bytes; o mesmo valor do Checkout. Sem ela, ou curta, o serviço não sobe e a mensagem cita a variável (nunca o valor) |
| `PORT` | `8086` | Porta HTTP |
| `SIMULATOR_MODE` | `CARTAO` | Modo inicial |
| `SIMULATOR_RESPONSE_DELAY_MS` | `10000` | `atrasoRespostaMs` inicial |
| `SIMULATOR_WEBHOOK_DELAY_MS` | `1000` | `atrasoWebhookMs` inicial |
| `SIMULATOR_WEBHOOK_TIMEOUT_MS` | `5000` | Tempo limite de cada entrega do webhook (conexão incluída) |
| `SIMULATOR_WEBHOOK_RETRY_INTERVAL_MS` | `2000` | Intervalo entre entregas automáticas |
| `SIMULATOR_WEBHOOK_MAX_ATTEMPTS` | `5` | Máximo de entregas automáticas |

Um valor inválido (modo desconhecido, atraso fora de 0 a 120000, segredo ausente ou curto) impede a subida.

## Estrutura

Gerado de [`services/_template`](../_template/) com `scripts/new-service.sh simulador 8086` e movido para `simulador-pagamento/` (o script usa o nome como pacote Java). Pacotes em `src/main/java/br/pucrs/eventflow/simulador/`:

| Pacote | Papel |
|---|---|
| `api` | `CobrancaController`, `ConfiguracaoController` e o tratador de erros |
| `application` | `CobrancaService`, `EstornoService`, `WebhookDeliveryService`, `ConfiguracaoService` e as portas |
| `domain` | Cartões de teste, modos, `Cobranca` e a notificação do webhook (alvo do gate de 70%) |
| `persistence` | Cobranças e chaves de idempotência em memória |
| `messaging` | Envio do webhook por HTTP e a assinatura (`WebhookSigner`) |
| `config` | Propriedades `simulator.*`, agendador e cliente HTTP |

O `ArchitectureTest` (ArchUnit) verifica as dependências entre as camadas. Os logs saem em JSON (formato ECS), uma linha por entrada, e o Actuator expõe só `/actuator/health`.

## Verificações

| Comando | O que faz |
|---|---|
| `./mvnw spotless:apply` | Formata o código (google-java-format) |
| `./mvnw spotless:check checkstyle:check` | Lint, como na pipeline |
| `./mvnw test` | Unitários e de ponta a ponta (a aplicação sobe numa porta aleatória com um receptor de webhook local; não precisa de Docker) |
| `./mvnw verify` | Os testes e o gate de 70% do pacote `domain` |
| `docker build -t eventflow-simulador-pagamento .` | Imagem do serviço |

Fora do contêiner: `PAGAMENTO_WEBHOOK_SECRET=<o mesmo do Checkout> ./mvnw spring-boot:run` (com o contêiner do Compose parado, pois usa a mesma porta).
