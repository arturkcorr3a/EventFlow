# Spec Delta

## MODIFIED Requirements

### Requirement: Rotas públicas
As únicas rotas que DEVEM (MUST) aceitar chamadas sem token são `/actuator/health` de cada serviço, o catálogo (`/api/inventario/catalogo/**`) e as imagens (`/api/inventario/imagens/**`) do Inventário, as rotas de sessão do IAM (`/api/iam/sessao`, autenticadas pelo cookie de sessão), a coleta de navegação da Telemetria (`POST /api/telemetria/navegacao`) e o webhook de pagamento do Checkout (`POST /internal/webhooks/pagamentos`, autenticado pela assinatura HMAC do corpo e fora das rotas do API Gateway).

#### Scenario: Saúde sem token
- **QUANDO** `GET /actuator/health` é chamado sem token em qualquer serviço
- **ENTÃO** o serviço responde `200`

#### Scenario: Catálogo sem token
- **QUANDO** `GET /api/inventario/catalogo/eventos` é chamado sem token
- **ENTÃO** o Inventário responde `200`

#### Scenario: Coleta de navegação sem token
- **QUANDO** `POST /api/telemetria/navegacao` é chamado sem token na Telemetria com um lote válido
- **ENTÃO** a Telemetria responde `202`

#### Scenario: Webhook de pagamento sem token
- **QUANDO** `POST /internal/webhooks/pagamentos` é chamado sem token no Checkout com um corpo assinado com o segredo compartilhado
- **ENTÃO** o Checkout responde `200`
- **E** a mesma chamada sem assinatura válida responde `401`

#### Scenario: Webhook fora do API Gateway
- **QUANDO** `POST /internal/webhooks/pagamentos` é chamado no API Gateway
- **ENTÃO** o gateway não o encaminha ao Checkout, porque só roteia `/api/**` e `/ws/**`
