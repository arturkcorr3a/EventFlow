# API Gateway

Ponto único de entrada HTTP e WebSocket da SPA, com Spring Cloud Gateway (variante reativa). Encaminha cada chamada ao serviço dono da rota e aplica a política de CORS na borda. A validação de JWT entra com a US-13/14.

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

Valores de exemplo em [`.env.example`](.env.example). Os logs saem em JSON (formato ECS), e `/actuator/health` é o único endpoint do Actuator exposto.

## Executar e verificar

| Comando | O que faz |
|---|---|
| `./mvnw spring-boot:run` | Sobe o gateway na porta 8080 |
| `./mvnw spotless:check checkstyle:check` | Lint, como na pipeline |
| `./mvnw verify` | Testes (WireMock no lugar dos serviços; não precisa de Docker) |
| `docker build -t eventflow-gateway .` | Imagem do gateway |
