# api-gateway Specification

## Purpose

Define o API Gateway como ponto único de entrada HTTP e WebSocket da SPA, encaminhando cada chamada ao microsserviço dono da rota e aplicando a política de CORS na borda.

## Requirements

### Requirement: Roteamento HTTP por prefixo
O gateway DEVE (MUST) encaminhar toda requisição cujo caminho comece com `/api/iam/`, `/api/inventario/`, `/api/checkout/`, `/api/emissao/` ou `/api/telemetria/` ao serviço de mesmo nome, preservando método, caminho, query string, cabeçalhos e corpo, e devolver ao cliente o status, os cabeçalhos e o corpo da resposta do serviço.

#### Scenario: Chamada roteada para o serviço dono
- **QUANDO** a SPA faz `GET /api/inventario/eventos?pagina=1` no gateway
- **ENTÃO** o serviço de Inventário recebe `GET /api/inventario/eventos?pagina=1`
- **E** o cliente recebe o status e o corpo devolvidos pelo Inventário

#### Scenario: Cada prefixo chega ao seu serviço
- **QUANDO** a SPA chama no gateway um caminho com cada um dos prefixos `/api/iam/`, `/api/inventario/`, `/api/checkout/`, `/api/emissao/` e `/api/telemetria/`
- **ENTÃO** cada chamada chega somente ao serviço correspondente ao prefixo

#### Scenario: Cabeçalhos de autenticação e idempotência preservados
- **QUANDO** a SPA faz `POST /api/checkout/pedidos` com os cabeçalhos `Authorization` e `Idempotency-Key` e um corpo JSON
- **ENTÃO** o Checkout recebe os dois cabeçalhos e o corpo sem alteração

#### Scenario: Erro do serviço repassado ao cliente
- **QUANDO** o serviço de destino responde `409` com um corpo JSON
- **ENTÃO** o gateway responde `409` com o mesmo corpo

### Requirement: Roteamento de WebSocket
O gateway DEVE (MUST) encaminhar ao serviço de Emissão as conexões WebSocket abertas em caminhos que comecem com `/ws/`, repassando as mensagens nos dois sentidos.

#### Scenario: Conexão WebSocket repassada à Emissão
- **QUANDO** a SPA abre uma conexão WebSocket em `/ws/pedidos/123` no gateway
- **ENTÃO** a conexão é estabelecida com o serviço de Emissão no mesmo caminho
- **E** uma mensagem enviada pela Emissão chega à SPA

### Requirement: Rota inexistente
O gateway DEVE (MUST) responder `404` a requisições cujo caminho não corresponda a nenhuma rota configurada, sem encaminhá-las a nenhum serviço.

#### Scenario: Caminho sem rota
- **QUANDO** a SPA faz `GET /api/desconhecido/recurso` no gateway
- **ENTÃO** o gateway responde `404`
- **E** nenhum serviço recebe a requisição

### Requirement: Serviço de destino indisponível
O gateway DEVE (MUST) responder `503` quando não conseguir conectar ao serviço de destino de uma rota, sem expor detalhes internos como endereço do serviço ou stack trace.

#### Scenario: Serviço fora do ar
- **QUANDO** a SPA chama `/api/telemetria/metricas` e o serviço de Telemetria não aceita conexões
- **ENTÃO** o gateway responde `503`
- **E** o corpo da resposta não contém o endereço interno do serviço nem stack trace

### Requirement: Política de CORS
O gateway DEVE (MUST) aceitar requisições de origem cruzada apenas das origens configuradas por variável de ambiente, respondendo às requisições de preflight `OPTIONS` com os métodos e cabeçalhos permitidos, incluindo `Authorization`, `Content-Type` e `Idempotency-Key`. Para as origens configuradas, o gateway DEVE permitir credenciais (cookies), de modo que o navegador envie e aceite o cookie de sessão do IAM.

#### Scenario: Preflight de origem permitida
- **QUANDO** um navegador envia `OPTIONS /api/checkout/pedidos` com `Origin` igual a uma origem configurada, `Access-Control-Request-Method: POST` e `Access-Control-Request-Headers: authorization, idempotency-key, content-type`
- **ENTÃO** o gateway responde com sucesso e com `Access-Control-Allow-Origin` igual a essa origem
- **E** `Access-Control-Allow-Headers` inclui `authorization`, `idempotency-key` e `content-type`

#### Scenario: Origem não permitida
- **QUANDO** um navegador envia uma requisição com `Origin` que não está entre as origens configuradas
- **ENTÃO** a resposta não contém `Access-Control-Allow-Origin`

#### Scenario: Credenciais permitidas para origem configurada
- **QUANDO** um navegador envia `OPTIONS /api/iam/sessao/renovacao` com `Origin` igual a uma origem configurada e `Access-Control-Request-Method: POST`
- **ENTÃO** a resposta contém `Access-Control-Allow-Credentials: true` e `Access-Control-Allow-Origin` igual a essa origem, nunca `*`

### Requirement: Saúde e logs do gateway
O gateway DEVE (MUST) expor `GET /actuator/health` respondendo `200` com `status` `UP` enquanto estiver em execução, e escrever seus logs na saída padrão em JSON, uma entrada por linha, com instante, nível, mensagem e o nome `gateway`.

#### Scenario: Gateway em execução
- **QUANDO** o gateway está em execução
- **ENTÃO** `GET /actuator/health` responde `200` com `"status": "UP"`

#### Scenario: Log do gateway em JSON
- **QUANDO** o gateway inicia
- **ENTÃO** cada linha de log é um objeto JSON válido contendo instante, nível, mensagem e o nome `gateway`
