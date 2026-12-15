# Checkout

Pedidos, checkout e transações. Mantém a máquina de estados do pedido (Criado, Reservado, Aguardando, Pago, Expirado), exige `Idempotency-Key` nas requisições de compra, integra o simulador de gateway de pagamento e publica os eventos de pagamento no Kafka pelo padrão Transactional Outbox.

## Pedido

O pedido nasce de uma reserva ativa do Inventário e avança pela máquina de estados da US-27 (spec [`pedido-estados`](../../openspec/specs/pedido-estados/spec.md); diagrama na seção 6.1 do [modelo de dados](../../docs/modelo-dados-conceitual.md)):

| Rota | O que faz |
|---|---|
| `POST /api/checkout/pedidos` | Cabeçalho `Idempotency-Key` obrigatório (seção [Idempotência](#idempotência)). Corpo `{ "reservaId": "<uuid>" }`. Lê a reserva no Inventário com o token do cliente e o evento no catálogo, cria o pedido com as cópias de cliente, evento, setores e preços e o leva de `CRIADO` a `RESERVADO`. `201` com `Location` e o pedido; `400` sem `reservaId` ou sem a chave; `401` sem token ou com token sem e-mail; `403` reserva de outro usuário; `404` reserva inexistente; `409` `RESERVA_INDISPONIVEL` (não `ATIVA` ou vencida), `PEDIDO_JA_EXISTE` ou `IDEMPOTENCY_KEY_EM_PROCESSAMENTO`; `422` chave usada com outro corpo; `503` Inventário fora do ar |
| `GET /api/checkout/pedidos/{pedidoId}` | O pedido com itens, transições aceitas e tentativas de pagamento (`pagamentos`), só para o dono (`404` para os demais) |
| `POST /api/checkout/pedidos/{pedidoId}/pagamentos` | Inicia o pagamento (US-30, seção [Pagamento](#pagamento)) |

```bash
curl -X POST http://localhost:8080/api/checkout/pedidos \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -H "Idempotency-Key: $(uuidgen)" \
  -d '{"reservaId":"<id da reserva criada em POST /api/inventario/reservas>"}'
```

Estados: `CRIADO`, `RESERVADO`, `AGUARDANDO`, `PAGO` e `EXPIRADO`; os dois últimos são finais. As transições são pedidas pelo caso de uso `PedidoService.transicionar(pedidoId, motivo)`, chamado pelo pagamento (US-30) e pelos eventos de reserva (US-32). Cada transição grava `historico_pedido` e, quando aceita, uma mensagem na outbox (agregado `PEDIDO`) na mesma transação: `order.paid` na chegada a `PAGO` e `order.status-changed` nas demais. Uma transição não permitida é gravada com `aceita = false` e registrada em log, sem mudar o pedido.

A restrição única em `pedido.reserva_id` impede dois pedidos para a mesma reserva, mesmo com chaves diferentes.

## Idempotência

As rotas de compra exigem o cabeçalho `Idempotency-Key` (US-28, spec [`idempotencia-checkout`](../../openspec/specs/idempotencia-checkout/spec.md)): um clique duplo ou uma nova tentativa depois de um erro de rede executa uma única vez e recebe a resposta original. As rotas são `POST /api/checkout/pedidos` (operação `CRIAR_PEDIDO`) e `POST /api/checkout/pedidos/{pedidoId}/pagamentos` (operação `PAGAR_PEDIDO`, US-30; o hash inclui o `pedidoId` do caminho). A semântica é a do [simulador de pagamento](../simulador-pagamento/README.md) (US-29). Decisões no [`design.md`](../../openspec/changes/archive/2026-12-02-us-28-idempotency-key/design.md) da mudança arquivada.

| Situação | Resposta |
|---|---|
| Sem o cabeçalho, ou em branco | `400` `IDEMPOTENCY_KEY_AUSENTE`; nada é executado |
| Chave com mais de 255 caracteres | `400` `IDEMPOTENCY_KEY_INVALIDA` |
| Chave nova | Executa; a chave é concluída com o status e o corpo da resposta na mesma transação do pedido |
| Mesma chave e mesmo corpo, já concluída | A resposta original (status, corpo e `Location`), com `Idempotent-Replayed: true`, sem reexecutar |
| Mesma chave e outro corpo | `422` `IDEMPOTENCY_KEY_REUSADA` |
| Mesma chave e mesmo corpo, ainda em execução | `409` `IDEMPOTENCY_KEY_EM_PROCESSAMENTO`; repita depois para obter a resposta original |
| A execução falhou (`4xx` de negócio, `503`) | A chave é liberada; a nova tentativa com a mesma chave executa de novo |
| Chave vencida (24 h) | Ignorada: vale como chave nova, qualquer que seja o corpo |

- **Escopo:** a chave vale por cliente (`sub` do token) e por operação (`CRIAR_PEDIDO`, `PAGAR_PEDIDO`). O mesmo valor usado por outro cliente, ou na outra operação, é outra chave.
- **"Mesmo corpo"** é o mesmo conteúdo: o hash (SHA-256) é calculado sobre a requisição já interpretada, então espaços, ordem dos campos e UUID em maiúsculas não contam como diferença.
- **Resposta original:** só respostas de sucesso ficam gravadas (`status_http` e `corpo_resposta` em `jsonb`, que pode reordenar as chaves do objeto; os campos e valores são os mesmos). A `Location` é refeita a partir do `id` do corpo.
- **Concorrência:** a chave é gravada `EM_PROCESSAMENTO` numa transação própria, confirmada antes de o pedido começar, e o `INSERT ... ON CONFLICT` do PostgreSQL garante que só uma requisição a obtém, com qualquer número de instâncias.
- **Instância que caiu:** uma chave em processamento há mais de `processing-timeout` (60 s) pode ser retomada por uma repetição com o mesmo corpo; se a requisição original ainda terminar, ela não conclui a chave e o seu pedido é desfeito.
- **Expiração e limpeza:** `expira_em = criada_em + 24 h`; o worker `IdempotencyKeyCleanup` apaga as vencidas a cada hora.
- **Configuração** (`eventflow.idempotencia` no `application.yaml`): `ttl` (`24h`), `processing-timeout` (`60s`), `cleanup-interval-ms` (`3600000`). Tabela `chave_idempotencia` da `V4__chave_idempotencia.sql` (seção 9.3 do [modelo de dados](../../docs/modelo-dados-conceitual.md)).

```bash
B=http://localhost:8080/api/checkout/pedidos
H=(-H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json")
K=$(uuidgen)

# Sem o cabeçalho: 400 IDEMPOTENCY_KEY_AUSENTE
curl -i -X POST $B "${H[@]}" -d '{"reservaId":"<reserva>"}'

# Primeira requisição: 201; repetição: 201 com o mesmo corpo e Idempotent-Replayed: true
curl -i -X POST $B "${H[@]}" -H "Idempotency-Key: $K" -d '{"reservaId":"<reserva>"}'
curl -i -X POST $B "${H[@]}" -H "Idempotency-Key: $K" -d '{"reservaId":"<reserva>"}'

# Mesma chave com outro corpo: 422 IDEMPOTENCY_KEY_REUSADA
curl -i -X POST $B "${H[@]}" -H "Idempotency-Key: $K" -d '{"reservaId":"<outra reserva>"}'

# Duas ao mesmo tempo com uma chave nova: uma 201, a outra 409 IDEMPOTENCY_KEY_EM_PROCESSAMENTO
K2=$(uuidgen)
for i in 1 2; do
  curl -s -o /dev/null -w '%{http_code}\n' -X POST $B "${H[@]}" -H "Idempotency-Key: $K2" \
    -d '{"reservaId":"<terceira reserva>"}' &
done; wait
```

No disparo simultâneo, se a primeira terminar antes de a segunda chegar, a segunda recebe a repetição (`201` com `Idempotent-Replayed: true`); os testes de integração seguram a primeira no Inventário para provar o `409`.

### Como o componente é usado

O componente tem três partes: `api/IdempotentRequests` (a borda: cabeçalho, hash, repetição, liberação na falha), `application/IdempotencyService` (reserva, conclusão, liberação e limpeza) e o `IdempotentCompletion<T>` que o caso de uso chama dentro da sua transação. O controlador valida a chave com `IdempotencyKey.of(clienteId, operacao, valor)` depois do token e antes do corpo e chama `idempotentRequests.execute(key, canonico, completion -> service...(..., completion), render, location)`. Na criação, o caso de uso conclui a chave na transação do pedido; no pagamento (US-30), na transação que grava a resposta síncrona do gateway, depois da chamada a ele ([design D7]({ARCH})): um erro do gateway libera a chave, e uma cobrança aceita (ou sem resposta no tempo limite) fica gravada com `202`, sem esperar o webhook. A chave que o Checkout envia ao simulador é outra: o id do `PAGAMENTO`.

## Pagamento

O cliente paga um pedido `RESERVADO` (US-30, spec [`pagamento-pedido`](../../openspec/specs/pagamento-pedido/spec.md); decisões D1 a D14 no [`design.md`](../../openspec/changes/archive/2026-12-02-us-30-pagar-pedido/design.md)). O resultado nunca vem na resposta: o simulador de pagamento ([`services/simulador-pagamento`](../simulador-pagamento/README.md)) o envia por webhook.

```mermaid
sequenceDiagram
    participant SPA
    participant CHK as Checkout
    participant SIM as Simulador
    SPA->>CHK: POST /api/checkout/pedidos/{id}/pagamentos (Idempotency-Key)
    CHK->>CHK: transação 1: PAGAMENTO PENDENTE, pedido AGUARDANDO
    CHK->>SIM: POST /cobrancas (Idempotency-Key = id do pagamento, timeout 3 s)
    SIM-->>CHK: 202 {transacaoId}
    CHK->>CHK: transação 2: grava transacaoId e conclui a chave
    CHK-->>SPA: 202 {pagamento, pedidoEstado: AGUARDANDO}
    SIM->>CHK: POST /internal/webhooks/pagamentos (X-Webhook-Assinatura)
    CHK->>CHK: evento_processado + PAGAMENTO e pedido (PAGO ou RESERVADO) + outbox
    CHK-->>SIM: 200
```

### Início

`POST /api/checkout/pedidos/{pedidoId}/pagamentos`, cabeçalho `Idempotency-Key` obrigatório, corpo `{ "numeroCartao": "4111111111111111" }` (12 a 19 dígitos; os [cartões de teste](../simulador-pagamento/README.md#cartões-de-teste) decidem o resultado). O número do cartão só vai ao simulador: não é gravado nem logado.

| Situação | Resposta |
|---|---|
| Pedido `RESERVADO` do cliente, mais de 60 s antes de `expiraEm`, gateway aceitou | `202` com `pagamento` (`PENDENTE`, com `transacaoId`) e `pedidoEstado` `AGUARDANDO` |
| Gateway sem resposta em 3 s (timeout) | `202` com o pagamento `PENDENTE` sem `transacaoId`; o pedido fica `AGUARDANDO` e o webhook decide. Se ele nunca vier, a expiração da reserva (US-32) encerra o pedido |
| Gateway respondeu erro (`5xx` ou `4xx`) | `502` `PAGAMENTO_FALHOU`; pagamento `FALHA`, pedido de volta a `RESERVADO` (motivo `PAGAMENTO_FALHOU`) e chave liberada |
| Circuito aberto, ou conexão recusada | `503` `GATEWAY_PAGAMENTO_INDISPONIVEL`; com o circuito aberto nada é gravado; com a conexão recusada, como no erro |
| Pedido de outro cliente ou inexistente | `404` `PEDIDO_NAO_ENCONTRADO` |
| Pedido `AGUARDANDO` | `409` `PAGAMENTO_EM_ANDAMENTO` |
| Pedido `PAGO` ou `EXPIRADO` | `409` `PEDIDO_ENCERRADO` |
| Menos de 60 s até `expiraEm` | `409` `PRAZO_PAGAMENTO_ENCERRADO`, sem transição |
| Sem `numeroCartao` válido | `400` `REQUISICAO_INVALIDA` |
| Sem a chave, chave reusada, em processamento | `400`, `422`, `409`, como na seção [Idempotência](#idempotência) |

**Circuit breaker** (Resilience4j, só o núcleo): janela das últimas 10 chamadas, abre com 50% de falhas a partir de 5 chamadas (`5xx`, timeout e erro de conexão; `4xx` não conta), fica aberto 30 s e então deixa passar 2 chamadas de teste. As mudanças de estado vão ao log em `WARN`.

### Webhook

`POST /internal/webhooks/pagamentos`, chamado pelo simulador pela rede interna (`urlRetorno` da cobrança, `PAGAMENTO_WEBHOOK_URL`). Fica fora de `/api/**`, então o API Gateway não o roteia; não exige JWT e é autenticado pela assinatura `X-Webhook-Assinatura: sha256=<hex>` (HMAC-SHA256 dos bytes do corpo com `PAGAMENTO_WEBHOOK_SECRET`): sem ela, ou diferente, `401`. O `webhookId` vai para `evento_processado` (consumidor `checkout`, origem `webhook`) na mesma transação do efeito, e a repetição responde `200` sem efeito. A resposta `200` traz `{ "efeito": ... }`:

| Webhook | Situação | Efeito |
|---|---|---|
| `APROVADO` | Pagamento `PENDENTE`, pedido `AGUARDANDO`, até 10 s antes de `expiraEm` | `APLICADO`: pagamento `APROVADO`, pedido `PAGO` e `order.paid` na outbox (o Inventário vende os assentos) |
| `APROVADO` | Mais tarde que isso, pedido `EXPIRADO`, ou pagamento já em `FALHA` | `ESTORNO_PENDENTE`: `PAGAMENTO_APROVADO` rejeitado no histórico (`aceita = false`) e pagamento `ESTORNO_PENDENTE` |
| `RECUSADO` | Pagamento `PENDENTE` | `APLICADO`: pagamento `RECUSADO` com o motivo; pedido de volta a `RESERVADO` antes de `expiraEm`. Nova tentativa com outra chave |
| qualquer | Mesmo `webhookId` de novo | `REPETIDO`, sem efeito |
| qualquer | Pagamento já decidido por outro webhook | `IGNORADO` |
| qualquer | Nenhum pagamento com a `referencia` ou o `transacaoId` | `DESCONHECIDO`, sem efeito |

### Estorno

O worker `EstornoWorker` roda a cada `eventflow.pagamento.estorno.interval-ms` (10 s), pega até 20 pagamentos `ESTORNO_PENDENTE` e pede o estorno ao simulador (`POST /cobrancas/{transacaoId}/estornos` com `Idempotency-Key: estorno-<id do pagamento>`); com `200`, grava `ESTORNADO`. Uma falha fica para o ciclo seguinte. O contador `eventflow_pagamento_estorno_total{resultado=solicitado|concluido|falha}` aparece em `/actuator/prometheus`.

### Testar pelo Compose

```bash
B=http://localhost:8080/api/checkout
H=(-H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json")

# 1. Reserva e pedido (seção Pedido); depois o pagamento: 202 e pedido AGUARDANDO
curl -i -X POST $B/pedidos/$PEDIDO/pagamentos "${H[@]}" -H "Idempotency-Key: $(uuidgen)" \
  -d '{"numeroCartao":"4111111111111111"}'
sleep 2; curl -s $B/pedidos/$PEDIDO "${H[@]}"     # estado PAGO, pagamentos[0].estado APROVADO

# Recusa: pedido volta a RESERVADO, e outro POST com chave nova tenta de novo
curl -X POST $B/pedidos/$PEDIDO/pagamentos "${H[@]}" -H "Idempotency-Key: $(uuidgen)" \
  -d '{"numeroCartao":"4000000000000002"}'

# Erro do gateway: 502 PAGAMENTO_FALHOU; lentidão: 202 em ~3 s e o resultado chega pelo webhook
curl -X POST $B/pedidos/$PEDIDO/pagamentos "${H[@]}" -H "Idempotency-Key: $(uuidgen)" \
  -d '{"numeroCartao":"4000000000000119"}'
curl -X POST $B/pedidos/$PEDIDO/pagamentos "${H[@]}" -H "Idempotency-Key: $(uuidgen)" \
  -d '{"numeroCartao":"4000000000000036"}'

# Circuito aberto: 5 falhas seguidas com o simulador em modo ERRO; o próximo pagamento dá 503
curl -X PUT http://localhost:8086/api/simulador-pagamento/configuracao \
  -H 'Content-Type: application/json' -d '{"modo":"ERRO"}'
curl -X DELETE http://localhost:8086/api/simulador-pagamento/configuracao   # volta ao normal

# Webhook repetido (mesmo webhookId): 200 com "efeito":"REPETIDO" no Checkout
curl -X POST http://localhost:8086/api/simulador-pagamento/cobrancas/$TRANSACAO/webhook/reenvios

# Webhook sem assinatura: 401
curl -i -X POST http://localhost:8083/internal/webhooks/pagamentos -H 'Content-Type: application/json' -d '{}'
```

## Estrutura

Projeto Spring Boot gerado a partir de [`services/_template`](../_template/) com `scripts/new-service.sh`. Os pacotes em `src/main/java/br/pucrs/eventflow/checkout/` seguem as camadas da [arquitetura C4](../../docs/arquitetura-c4.md) (seção 5):

| Pacote | Papel |
|---|---|
| `api` | Controladores HTTP/WebSocket, sob o prefixo `/api/checkout` |
| `application` | Casos de uso e portas de saída |
| `domain` | Regras de negócio em Java puro (alvo da cobertura mínima de 70%) |
| `persistence` | Acesso ao banco `checkout_db` |
| `messaging` | Consumidores e produtores Kafka |
| `workers` | Tarefas agendadas |
| `inventario`, `gatewaypagamento` | Clientes HTTP do Inventário (US-27) e do gateway de pagamento (US-30) |
| `config` | Configuração do Spring |

O teste `ArchitectureTest` (ArchUnit) impede dependências fora dessas regras.

Nomes: só os termos de domínio ficam em português (por exemplo, `Reserva`, `Pedido`, `EstadoReserva`), alinhados ao [modelo de dados](../../docs/modelo-dados-conceitual.md). O resto do código (classes técnicas, métodos, variáveis, testes, comentários e mensagens de log) fica em inglês, como em `ReservaRepository` e `PedidoController`.

## Configuração

| Variável | Obrigatória | Padrão | Uso |
|---|---|---|---|
| `DB_URL` | Sim | — | URL JDBC do banco `checkout_db` |
| `DB_USER` | Sim | — | Usuário do banco |
| `DB_PASSWORD` | Sim | — | Senha do banco |
| `PORT` | Não | `8083` | Porta HTTP |
| `KEYCLOAK_ISSUER_URI` | Sim | — | Emissor esperado no `iss` do JWT (`http://localhost:8180/realms/eventflow`) |
| `KEYCLOAK_JWK_SET_URI` | Sim | — | Chaves públicas (JWKS) do realm, para validar a assinatura do JWT |
| `KAFKA_BOOTSTRAP_SERVERS` | Sim | — | Kafka onde o worker do Outbox publica (`kafka:9092` no Compose, `localhost:9094` no host); também dos consumidores da US-32 |
| `INVENTARIO_URL` | Não | `http://localhost:8082` | Endereço interno do Inventário, lido na criação do pedido (US-27); o Compose passa `http://inventario:8082` |
| `PAGAMENTO_WEBHOOK_SECRET` | Sim | — | Segredo do HMAC-SHA256 do webhook de pagamento, compartilhado com o simulador; pelo menos 32 bytes (US-30) |
| `PAGAMENTO_GATEWAY_URL` | Não | `http://localhost:8086` | Endereço interno do simulador de pagamento; o Compose passa `http://simulador-pagamento:8086` |
| `PAGAMENTO_WEBHOOK_URL` | Não | `http://localhost:8083/internal/webhooks/pagamentos` | `urlRetorno` enviada nas cobranças; o Compose passa `http://checkout:8083/internal/webhooks/pagamentos` |

Margens, timeouts, circuit breaker e o intervalo do estorno ficam em `eventflow.pagamento` no `application.yaml` (`margem-inicio` 60 s, `margem-confirmacao` 10 s, `gateway.timeout` 3 s, `gateway.connect-timeout` 1 s, `circuit-breaker.*`, `estorno.interval-ms` 10000 e `estorno.lote` 20).

Sem uma variável obrigatória, o serviço não sobe e informa qual está faltando (`RequiredEnvironmentVariables`). Valores de exemplo estão em [`.env.example`](.env.example).

As migrações ficam em `src/main/resources/db/migration` e são aplicadas pelo Flyway na subida. A `V1__base.sql` não cria tabelas; as novas migrações começam em `V2`.

## Autorização

Toda rota sob `/api/checkout` exige um access token do realm `eventflow`, validado pelas chaves públicas (JWKS), pelo emissor e pela expiração; sem token válido, `401`. Os papéis vêm de `realm_access.roles` (US-14), por prefixo de caminho:

| Rota | Papel exigido |
|---|---|
| `/api/checkout/admin/**` | `ADMIN` |
| `/api/checkout/organizador/**` | `ORGANIZADOR` |
| `/api/checkout/operador/**` | `OPERADOR` |
| demais rotas de `/api/checkout` | qualquer papel |

Papel insuficiente recebe `403`, e nenhum papel substitui outro. Só `/actuator/health` e o webhook de pagamento (`POST /internal/webhooks/pagamentos`, autenticado pela assinatura HMAC e fora do API Gateway; US-30) aceitam chamada sem token. A matriz completa está na spec [`autorizacao-rbac`](../../openspec/specs/autorizacao-rbac/spec.md).

## Executar localmente

O [`docker-compose.yml`](../../docker-compose.yml) da raiz sobe o serviço com o banco e as demais dependências (passo a passo no [README da raiz](../../README.md#ambiente-local)):

```bash
docker compose up -d --wait checkout
curl http://localhost:8083/actuator/health
```

Para rodar o serviço fora do contêiner (pela IDE ou com o Maven), suba as dependências pelo Compose e pare o contêiner do serviço, que usa a mesma porta. O [`.env.example`](.env.example) já aponta para o PostgreSQL do Compose:

```bash
docker compose up -d --wait checkout && docker compose stop checkout
set -a; source .env.example; set +a
./mvnw spring-boot:run
```

Os logs saem em JSON (formato ECS), uma linha por entrada.

## Verificações

| Comando | O que faz |
|---|---|
| `./mvnw spotless:apply` | Formata o código (google-java-format) |
| `./mvnw spotless:check checkstyle:check` | Lint, como na pipeline |
| `./mvnw test` | Testes unitários e regras de arquitetura |
| `./mvnw verify` | Unitários, integração com Testcontainers (requer Docker) e cobertura do domínio |
| `docker build -t eventflow-checkout .` | Imagem do serviço |

## Outbox

Todo evento de domínio do Checkout sai pelo padrão Transactional Outbox (US-31), conforme a spec [`outbox-checkout`](../../openspec/specs/outbox-checkout/spec.md):

- **Gravação.** O caso de uso grava o evento com `OutboxRepository.registrar(...)` na mesma transação da mudança de estado. Se a transação for desfeita, a linha também some; nada é publicado no Kafka de dentro dela. A tabela `outbox` vem da `V2__outbox.sql` e segue a seção 9 do [modelo de dados](../../docs/modelo-dados-conceitual.md).
- **Publicação.** O worker `OutboxRelay` roda a cada `outbox.relay.interval-ms` (1 s) e publica as linhas pendentes em ordem de `sequencia`, uma por vez, no tópico do agregado (`PEDIDO` → `checkout.pedidos`), com o envelope de [`docs/estrutura-mensageria-kafka.md`](../../docs/estrutura-mensageria-kafka.md) (`source` `checkout`) e o id do agregado como chave. `publicado_em` só é preenchido depois da confirmação do broker.
- **Ordem por agregado.** O ciclo para na primeira falha, e um *advisory lock* do PostgreSQL deixa só uma instância do Checkout publicar por vez; assim nenhum evento de um pedido sai antes de um anterior do mesmo pedido.
- **Kafka fora do ar.** As linhas ficam pendentes, o worker registra um aviso no log e tenta de novo no ciclo seguinte; quando o broker volta, elas saem na ordem. A entrega é *at-least-once* com o `eventId` igual ao `id` da linha, para o consumidor deduplicar em `EVENTO_PROCESSADO`.
- **Produtor.** `acks=all` e `enable.idempotence=true` (`spring.kafka.producer` no `application.yaml`).
- **Observação.** O gauge `eventflow_outbox_pending` em `/actuator/prometheus` mostra quantas linhas esperam publicação (US-44).

Os testes de integração desligam o worker com `--outbox.relay.enabled=false` e chamam o relay diretamente (`OutboxRelayIT`, com PostgreSQL e Kafka via Testcontainers).

## Consumidores

O Checkout consome `inventario.reservas` no grupo `checkout` para manter o pedido coerente com a reserva (US-32, spec [`consistencia-pedido`](../../openspec/specs/consistencia-pedido/spec.md)):

| Tipo | Efeito no pedido da reserva |
|---|---|
| `reservation.expired` | Motivo `RESERVA_EXPIRADA`: `RESERVADO` ou `AGUARDANDO` → `EXPIRADO` |
| `reservation.cancelled` | Motivo `RESERVA_CANCELADA`: `RESERVADO` ou `AGUARDANDO` → `EXPIRADO` (não há estado `CANCELADO`) |
| `reservation.created` e demais | Ignorados, sem gravar nada |

- **Transição.** O consumidor chama `PedidoService.transicionar`, então histórico e outbox seguem a máquina de estados. Uma reserva sem pedido (o cliente não chegou ao checkout) conclui a mensagem sem efeito. Se o pedido já estiver `PAGO`, a transição é rejeitada e gravada com `aceita = false` (`PAGO`→`EXPIRADO`): é o rastro da corrida entre pagamento e expiração. A US-30 a evita com as margens de início e de aprovação e estorna a aprovação que chega tarde (seção [Pagamento](#pagamento)).
- **Idempotência.** O `eventId` vai para `evento_processado` (`V5__evento_processado.sql`, consumidor `checkout`) na mesma transação do efeito; a mensagem repetida é descartada.
- **Falhas.** Confirmação do offset por mensagem, depois do commit. Falha transitória: 3 retentativas com espera de 1 s, 2 s e 4 s (`consumer.retry.*` no `application.yaml`) e, depois, `inventario.reservas.DLT` na mesma partição. JSON inválido, `schemaVersion` diferente de 1 ou mensagem sem `payload.reservaId` vão direto para a DLT.
- **Testes.** Os listeners ficam desligados por padrão nos testes (`src/test/resources/application.properties`), porque os ITs antigos apontam para `localhost:9094`, a porta do Kafka do Compose. O `ConsistenciaPedidoIT` os liga com `--spring.kafka.listener.auto-startup=true`, com PostgreSQL e Kafka via Testcontainers.
