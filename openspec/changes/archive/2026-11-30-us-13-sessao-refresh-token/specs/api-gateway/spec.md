## MODIFIED Requirements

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
