# idempotencia-checkout Specification

## Purpose
Define o cabeçalho `Idempotency-Key` nas rotas de compra do Checkout (US-28): uma repetição da mesma requisição, por clique duplo ou nova tentativa após erro de rede, executa uma única vez e recebe a resposta original, sem criar dois pedidos nem duas cobranças.

## Requirements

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

### Requirement: Escopo da chave por cliente e operação
Uma chave DEVE (MUST) valer só para o cliente do token (`sub`) e para a operação da rota (`CRIAR_PEDIDO`, e `PAGAR_PEDIDO` na US-30). O mesmo valor usado por outro cliente, ou em outra operação, é uma chave independente.

#### Scenario: Mesma chave para clientes diferentes
- **QUANDO** dois clientes criam pedidos, cada um com a sua reserva, usando o mesmo valor de `Idempotency-Key`
- **ENTÃO** os dois pedidos são criados com `201`, sem `422` nem resposta repetida

#### Scenario: Mesma chave em outra operação
- **QUANDO** um cliente já concluiu a criação de pedido com uma chave e a mesma chave é reservada para a operação `PAGAR_PEDIDO`
- **ENTÃO** a reserva da chave na operação `PAGAR_PEDIDO` é aceita como chave nova

### Requirement: Repetição devolve a resposta original
Uma requisição com chave já concluída e o mesmo corpo DEVE (MUST) receber o status e o corpo gravados na conclusão, mais o cabeçalho `Idempotent-Replayed: true`, sem reexecutar a operação. Na criação de pedido, a repetição também traz a `Location` do pedido original. Só respostas de sucesso ficam gravadas.

#### Scenario: Clique duplo na criação do pedido
- **QUANDO** o cliente repete a criação com a mesma `Idempotency-Key` e o mesmo corpo, depois de receber `201`
- **ENTÃO** a resposta é `201` com o mesmo corpo, a mesma `Location` e `Idempotent-Replayed: true`
- **E** continua existindo um único pedido para a reserva, com uma única mensagem na outbox, e o Inventário não é consultado de novo

#### Scenario: Resposta original mesmo após o pedido mudar
- **QUANDO** o pedido criado com uma chave avança para `AGUARDANDO` e o cliente repete a criação com a mesma chave e o mesmo corpo
- **ENTÃO** a resposta traz o pedido como foi devolvido na criação, com `estado` `RESERVADO`

#### Scenario: Corpo com outra formatação
- **QUANDO** o cliente repete a criação com a mesma chave e o mesmo `reservaId`, mas com espaços diferentes e o UUID em maiúsculas
- **ENTÃO** a requisição é tratada como repetição e recebe a resposta original com `Idempotent-Replayed: true`

### Requirement: Chave reaproveitada com outro corpo
Uma requisição com chave existente e não vencida, do mesmo cliente e da mesma operação, mas com corpo diferente do gravado, DEVE (MUST) receber `422` `IDEMPOTENCY_KEY_REUSADA`, sem executar a operação. A comparação usa o conteúdo da requisição (campos do corpo e, quando houver, parâmetros do caminho), não a formatação do JSON.

#### Scenario: Mesma chave para outra reserva
- **QUANDO** o cliente, depois de criar um pedido com uma chave, envia a criação com a mesma chave e outro `reservaId`
- **ENTÃO** o Checkout responde `422` com o código `IDEMPOTENCY_KEY_REUSADA`
- **E** nenhum pedido é criado para a segunda reserva

#### Scenario: Corpo diferente enquanto a chave está em processamento
- **QUANDO** uma requisição com a chave ainda está em execução e chega outra com a mesma chave e outro `reservaId`
- **ENTÃO** a segunda recebe `422` com o código `IDEMPOTENCY_KEY_REUSADA`

### Requirement: Requisições simultâneas com a mesma chave
A chave DEVE (MUST) ficar gravada em processamento, numa transação confirmada, antes de a operação executar, para que uma requisição simultânea a enxergue. Com a mesma chave e o mesmo corpo, só uma requisição executa; a outra recebe `409` `IDEMPOTENCY_KEY_EM_PROCESSAMENTO` e pode repetir depois para obter a resposta original.

#### Scenario: Segunda requisição durante a execução da primeira
- **QUANDO** a criação do pedido com uma chave ainda espera o Inventário e o cliente envia a mesma requisição de novo
- **ENTÃO** a segunda recebe `409` com o código `IDEMPOTENCY_KEY_EM_PROCESSAMENTO`
- **E** a chave já está gravada como em processamento enquanto a primeira executa
- **E** a primeira termina com `201` e existe um único pedido para a reserva

#### Scenario: Duas requisições disparadas juntas
- **QUANDO** duas requisições idênticas com a mesma chave são enviadas ao mesmo tempo
- **ENTÃO** uma recebe `201` e a outra `409` `IDEMPOTENCY_KEY_EM_PROCESSAMENTO`
- **E** o Inventário é consultado uma única vez e existe um único pedido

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

### Requirement: Retomada de chave presa em processamento
Uma chave em processamento há mais tempo que o limite de processamento (60 segundos por padrão, configurável), sinal de que a instância que a reservou caiu, DEVE (MUST) poder ser retomada por uma requisição com o mesmo corpo, que então executa normalmente. A requisição original, se ainda terminar, não conclui a chave e tem o seu efeito desfeito.

#### Scenario: Instância caiu no meio da criação
- **QUANDO** uma chave ficou em processamento há mais de 60 segundos e o cliente repete a requisição com o mesmo corpo
- **ENTÃO** a requisição é executada e responde `201`

### Requirement: Expiração das chaves em 24 horas
Toda chave DEVE (MUST) expirar 24 horas depois de criada (valor configurável). Uma chave vencida é ignorada: a mesma chave volta a ser aceita como nova, qualquer que seja o corpo. Uma rotina agendada apaga as chaves vencidas.

#### Scenario: Chave reutilizada depois de 24 horas
- **QUANDO** passaram mais de 24 horas desde que a chave foi concluída e o cliente a usa de novo, com outro `reservaId`
- **ENTÃO** a requisição é executada como nova e responde `201`, sem `422` nem `Idempotent-Replayed`

#### Scenario: Limpeza das chaves vencidas
- **QUANDO** a rotina de limpeza roda com chaves vencidas e chaves ainda válidas no banco
- **ENTÃO** só as vencidas são apagadas
