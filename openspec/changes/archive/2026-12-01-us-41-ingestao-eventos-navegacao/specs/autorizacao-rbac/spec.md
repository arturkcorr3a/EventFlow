# Spec Delta

## MODIFIED Requirements

### Requirement: Rotas públicas
As únicas rotas que DEVEM (MUST) aceitar chamadas sem token são `/actuator/health` de cada serviço, o catálogo (`/api/inventario/catalogo/**`) e as imagens (`/api/inventario/imagens/**`) do Inventário, as rotas de sessão do IAM (`/api/iam/sessao`, autenticadas pelo cookie de sessão) e a coleta de navegação da Telemetria (`POST /api/telemetria/navegacao`).

#### Scenario: Saúde sem token
- **QUANDO** `GET /actuator/health` é chamado sem token em qualquer serviço
- **ENTÃO** o serviço responde `200`

#### Scenario: Catálogo sem token
- **QUANDO** `GET /api/inventario/catalogo/eventos` é chamado sem token
- **ENTÃO** o Inventário responde `200`

#### Scenario: Coleta de navegação sem token
- **QUANDO** `POST /api/telemetria/navegacao` é chamado sem token na Telemetria com um lote válido
- **ENTÃO** a Telemetria responde `202`
