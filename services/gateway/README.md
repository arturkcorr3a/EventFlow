# API Gateway

Ponto único de entrada HTTP e WebSocket da SPA, com Spring Cloud Gateway (variante reativa). Encaminha cada chamada ao serviço dono da rota, aplica a política de CORS e valida o JWT na borda (US-14).

## Rotas

Os caminhos são repassados sem reescrita: `/api/inventario/eventos` chega ao Inventário como `/api/inventario/eventos`. Por isso os controladores de cada serviço usam o prefixo `/api/<servico>`.

| Caminho | Destino | Variável |
|---|---|---|
| `/api/iam/**` | IAM | `IAM_URL` |
| `/api/inventario/**` | Inventário | `INVENTARIO_URL` |
| `/api/checkout/**` | Checkout | `CHECKOUT_URL` |
| `/api/emissao/**` | Emissão | `EMISSAO_URL` |
| `/api/telemetria/**` | Telemetria | `TELEMETRIA_URL` |
| `/ws/**` (WebSocket) | Emissão | `EMISSAO_URL` |

Comportamentos da borda:

- Caminho sem rota: `404`, sem chamar nenhum serviço.
- Serviço de destino sem aceitar conexão: `503`, sem endereço interno nem stack trace no corpo (`ServiceUnavailableFilter`).
- CORS: só as origens de `CORS_ALLOWED_ORIGINS`, com os cabeçalhos `Authorization`, `Content-Type` e `Idempotency-Key`. Os serviços não configuram CORS.
- JWT (US-14, `JwtValidationFilter`): requisição com `Authorization: Bearer` tem o token validado pelas chaves públicas (JWKS) do realm, pelo emissor e pela expiração. Token rejeitado recebe `401` com `WWW-Authenticate: Bearer` (e os cabeçalhos de CORS, para a SPA ler o status e renovar a sessão), sem chegar ao serviço; JWKS inacessível, `503`. Sem token, a requisição segue e o serviço decide. As rotas de sessão (`/api/iam/sessao/**`) não são validadas, porque a SPA as chama com o token vencido. O gateway não aplica papéis: a matriz papel × rota fica em cada serviço (spec [`autorizacao-rbac`](../../openspec/specs/autorizacao-rbac/spec.md)).

## Configuração

| Variável | Padrão |
|---|---|
| `PORT` | `8080` |
| `IAM_URL` | `http://localhost:8081` |
| `INVENTARIO_URL` | `http://localhost:8082` |
| `CHECKOUT_URL` | `http://localhost:8083` |
| `EMISSAO_URL` | `http://localhost:8084` |
| `TELEMETRIA_URL` | `http://localhost:8085` |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173` (lista separada por vírgula) |
| `KEYCLOAK_ISSUER_URI` | `http://localhost:8180/realms/eventflow` (emissor esperado no `iss`) |
| `KEYCLOAK_JWK_SET_URI` | `http://localhost:8180/realms/eventflow/protocol/openid-connect/certs` (no Compose, o endereço interno `http://keycloak:8080/...`) |

Valores de exemplo em [`.env.example`](.env.example). No [`docker-compose.yml`](../../docker-compose.yml) da raiz, as URLs apontam para os contêineres (`http://iam:8081` etc.) e `CORS_ALLOWED_ORIGINS` aceita a SPA do Compose (`http://localhost:3000`) e a do Vite (`http://localhost:5173`). Os logs saem em JSON (formato ECS), e `/actuator/health` é o único endpoint do Actuator exposto.

## Executar e verificar

| Comando | O que faz |
|---|---|
| `docker compose up -d --wait gateway` (na raiz) | Sobe o gateway com os cinco serviços e as dependências deles |
| `./mvnw spring-boot:run` | Sobe o gateway na porta 8080 |
| `./mvnw spotless:check checkstyle:check` | Lint, como na pipeline |
| `./mvnw verify` | Testes (WireMock no lugar dos serviços; não precisa de Docker) |
| `docker build -t eventflow-gateway .` | Imagem do gateway |
