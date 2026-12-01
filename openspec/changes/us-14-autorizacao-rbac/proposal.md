# Proposal

## Why

A US-14 ([cartão no Trello](https://trello.com/c/592yjKFI/32-us-14-autoriza%C3%A7%C3%A3o-rbac-em-todas-as-rotas)) pede que cada rota aceite só os papéis autorizados, para que um Cliente nunca acesse funções de Organizador ou Operador. Hoje só o IAM e o Inventário validam o JWT. Só o Inventário tem regra por papel (`/api/inventario/organizador/**` exige `ORGANIZADOR`). Checkout, Emissão e Telemetria não têm Spring Security, o gateway apenas repassa o `Authorization` e a SPA mostra a todos os links de Organizador, Operador e Administração. As próximas histórias do épico E2 (US-15 organizadores, US-16 usuários, US-17 auditoria) e as rotas de Operador (E7) precisam dessas regras prontas.

Critérios de aceitação da história:

1. Todo serviço valida assinatura, expiração e emissor do JWT pelas chaves públicas (JWKS) do provedor.
2. Requisição sem token devolve 401; papel insuficiente devolve 403.
3. O Organizador só altera os próprios eventos.
4. A SPA esconde menus e rotas que o papel não pode acessar.

## What Changes

- **Matriz papel × rota** única para os serviços, por prefixo de caminho: `/api/<servico>/admin/**` exige `ADMIN`, `/api/<servico>/organizador/**` exige `ORGANIZADOR`, `/api/<servico>/operador/**` exige `OPERADOR`; as rotas públicas são listadas uma a uma (saúde, catálogo e imagens do Inventário, sessão do IAM) e o restante exige um token válido de qualquer papel. Nenhum papel substitui outro: `ADMIN` não entra em rota de Organizador ou de Operador.
- **Checkout, Emissão e Telemetria** passam a ser resource servers OAuth2: validam o JWT pelo JWKS do Keycloak (assinatura, emissor e expiração), convertem `realm_access.roles` em papéis e aplicam a matriz. `KEYCLOAK_ISSUER_URI` e `KEYCLOAK_JWK_SET_URI` passam a ser obrigatórias nesses serviços. O Compose já as passa.
- **Inventário** acrescenta as regras de `admin/**` e `operador/**` à configuração existente. A propriedade do evento (Organizador só vê e altera os próprios eventos, mapas e lotes, com `404` para os dos outros) já existe; ganha teste que cobre todas as rotas de escrita.
- **IAM** recebe o `SecurityConfig` compartilhado entre US-14, US-15 e US-17: conversor de papéis e `/api/iam/admin/**` exigindo `ADMIN`.
- **API Gateway** valida o JWT na borda quando a requisição traz `Authorization: Bearer`: token inválido, expirado ou de outro emissor recebe `401` sem chegar ao serviço, com os cabeçalhos de CORS. As rotas de sessão do IAM ficam de fora, porque são chamadas justamente com o token vencido. Sem token, a requisição segue, e o serviço decide. O gateway não aplica papéis: a matriz fica nos serviços.
- **SPA:** `AuthUser` ganha `roles`, lidos do access token. O menu do cabeçalho mostra "Organizador", "Meus eventos", "Operador" e "Administração" só para quem tem o papel. Uma guarda por prefixo de caminho (`/admin` → `ADMIN`, `/organizador` → `ORGANIZADOR`, `/operador` → `OPERADOR`) mostra o convite para entrar a quem não tem sessão e "Acesso negado" a quem não tem o papel, sem reestruturar `routes.tsx`. A página `/admin` vira um hub com links para "Organizadores" e "Auditoria de credenciais".

Fora do escopo: gestão de organizadores (US-15), de usuários e papéis (US-16) e auditoria (US-17); autenticação do handshake WebSocket (US-37) e dos webhooks de pagamento (E5), que hoje caem na regra "qualquer token válido"; biblioteca Java compartilhada entre os serviços.

## Capabilities

### New Capabilities

- `autorizacao-rbac`: validação do JWT em todos os serviços e no gateway, a matriz papel × rota com `401` e `403`, a propriedade dos recursos do Organizador e o controle de acesso por papel na SPA (menu e guarda de rotas).

### Modified Capabilities

- `spa-base`: o requisito "Layout comum" deixa de mostrar sempre os links de Organizador, Operador e Administração; cada um aparece só para quem tem o papel correspondente.

## Impact

- **Serviços:** `services/checkout`, `services/emissao` e `services/telemetria` ganham o starter `spring-boot-starter-security-oauth2-resource-server`, `config/SecurityConfig`, duas variáveis obrigatórias e testes de integração de autorização. `services/inventario` muda só o `SecurityConfig` e ganha testes. `services/iam` recebe a cópia do `SecurityConfig` compartilhado e um teste novo.
- **Gateway:** dependência `spring-security-oauth2-jose`, um filtro global de validação de JWT e testes. Lê as variáveis `KEYCLOAK_ISSUER_URI` e `KEYCLOAK_JWK_SET_URI`, que o Compose já passa ao gateway.
- **SPA:** `frontend/src/auth/*`, `app/Layout.tsx`, `pages/pages.tsx` e os testes. O usuário padrão dos testes passa a ter todos os papéis.
- **Documentos:** `docs/arquitetura-c4.md` (linha de estado da US-14) e READMEs do gateway e dos serviços alterados.
- **Outras branches:** US-15 e US-17 copiam o mesmo `SecurityConfig` do IAM. Os PRs #28, #29 e #30 (US-23/24/25) alteram linhas vizinhas do `SecurityConfig` do Inventário, o que deve gerar conflito de merge simples.
