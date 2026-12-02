# Spec Delta

## MODIFIED Requirements

### Requirement: Cabeçalho obrigatório nas rotas de compra
As rotas de compra do Checkout DEVEM (MUST) exigir o cabeçalho `Idempotency-Key`, com 1 a 255 caracteres: `POST /api/checkout/pedidos` e `POST /api/checkout/pedidos/{pedidoId}/pagamentos` (US-30). Sem o cabeçalho, ou com ele em branco, a resposta é `400` `IDEMPOTENCY_KEY_AUSENTE`; com mais de 255 caracteres, `400` `IDEMPOTENCY_KEY_INVALIDA`. Nos dois casos nada é executado nem gravado.

#### Scenario: Criação de pedido sem a chave
- **QUANDO** um cliente autenticado envia `POST /api/checkout/pedidos` com uma reserva ativa e sem o cabeçalho `Idempotency-Key`
- **ENTÃO** o Checkout responde `400` com o código `IDEMPOTENCY_KEY_AUSENTE`
- **E** nenhum pedido é criado e o Inventário não é consultado

#### Scenario: Chave em branco
- **QUANDO** o cliente envia a criação com `Idempotency-Key` contendo só espaços
- **ENTÃO** o Checkout responde `400` com o código `IDEMPOTENCY_KEY_AUSENTE`

#### Scenario: Chave longa demais
- **QUANDO** o cliente envia a criação com uma `Idempotency-Key` de 256 caracteres
- **ENTÃO** o Checkout responde `400` com o código `IDEMPOTENCY_KEY_INVALIDA`
- **E** nenhum pedido é criado

#### Scenario: Primeira requisição com a chave
- **QUANDO** o cliente envia a criação com uma reserva ativa e uma `Idempotency-Key` nova
- **ENTÃO** o pedido é criado e a resposta é `201`, sem o cabeçalho `Idempotent-Replayed`
- **E** a chave fica concluída com o status e o corpo dessa resposta, com expiração 24 horas depois da criação

#### Scenario: Pagamento sem a chave
- **QUANDO** o dono de um pedido `RESERVADO` envia `POST /api/checkout/pedidos/{pedidoId}/pagamentos` sem o cabeçalho `Idempotency-Key`
- **ENTÃO** o Checkout responde `400` com o código `IDEMPOTENCY_KEY_AUSENTE`
- **E** o pedido continua `RESERVADO` e o gateway não é chamado

### Requirement: Conclusão na transação do efeito e liberação na falha
A chave DEVE (MUST) ser concluída com o status e o corpo da resposta na mesma transação que grava o efeito: o pedido, na criação; no pagamento, a transação que grava a resposta síncrona do gateway (cobrança aceita ou timeout), sem esperar o webhook. Se a operação falhar, por erro de negócio, de infraestrutura ou do gateway, a chave é liberada, de modo que uma nova tentativa com a mesma chave é processada como nova.

#### Scenario: Nova tentativa depois de o Inventário falhar
- **QUANDO** a criação com uma chave recebe `503` `INVENTARIO_INDISPONIVEL` e o cliente repete a mesma requisição depois que o Inventário volta
- **ENTÃO** a nova tentativa cria o pedido e responde `201`, sem `Idempotent-Replayed`

#### Scenario: Erro de negócio não fica gravado
- **QUANDO** a criação com uma chave recebe `404` `RESERVA_NAO_ENCONTRADA`
- **ENTÃO** a chave não fica gravada no banco

#### Scenario: Conclusão perdida desfaz o efeito
- **QUANDO** a conclusão da chave falha dentro da transação do pedido, porque outra requisição retomou a chave
- **ENTÃO** a transação é desfeita e o pedido não é gravado

#### Scenario: Pagamento concluído antes do webhook
- **QUANDO** o pagamento com uma chave recebe `202` e o cliente repete a mesma requisição antes de o webhook chegar
- **ENTÃO** a repetição recebe `202` com o mesmo corpo e `Idempotent-Replayed: true`
- **E** existe uma única tentativa de pagamento e o gateway foi chamado uma única vez

#### Scenario: Mesma chave para outro pedido
- **QUANDO** o cliente, depois de pagar um pedido com uma chave, usa a mesma chave para pagar outro pedido seu
- **ENTÃO** o Checkout responde `422` com o código `IDEMPOTENCY_KEY_REUSADA`
