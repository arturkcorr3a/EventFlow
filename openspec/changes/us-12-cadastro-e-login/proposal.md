# Proposal

## Why

A US-12 ([cartão no Trello](https://trello.com/c/HQg1qI0X/26-us-12-cadastro-e-login-do-cliente)) pede que o Cliente consiga criar uma conta e entrar na plataforma, condição para reservar e comprar ingressos (E4 e E5). Hoje a SPA tem só a página provisória `/login`, o IAM não tem rotas de negócio e o realm do Keycloak (trazido pela US-09) não aceita autocadastro. As demais histórias do épico E2 (sessão, RBAC, organizadores, usuários e auditoria) dependem de existir um usuário autenticado com papel no token.

Critérios de aceitação da história:

1. O cadastro cria o usuário no provedor de identidade com o papel Cliente.
2. O login usa OpenID Connect com PKCE e devolve um access token JWT assinado.
3. Credenciais inválidas mostram erro sem revelar se o e-mail existe.

## What Changes

- Realm `eventflow` do Keycloak (`infra/keycloak/eventflow-realm.json`) com autocadastro habilitado e e-mail como nome de usuário. O papel `CLIENTE` continua vindo do papel padrão `default-roles-eventflow`. O arquivo é o mesmo da US-09 (PR #14, ainda aberto), copiado sem alteração e depois ajustado.
- Cadastro e login feitos nas páginas hospedadas pelo Keycloak, com fluxo de código de autorização e PKCE (S256) a partir da SPA pelo cliente público `eventflow-spa`. A SPA não recebe nem guarda senha.
- SPA: página `/login` com as ações "Entrar" e "Criar conta", rota de retorno `/auth/callback`, página `/perfil` e cabeçalho que mostra o nome do usuário autenticado no lugar de "Entrar".
- IAM: validação do JWT do Keycloak (assinatura pelo JWKS, emissor e expiração), tabela `usuario` no `iam_db` e rota `GET /api/iam/me`, que cria ou atualiza o perfil do usuário a partir do token e o devolve com os papéis.
- Atualização da `docs/arquitetura-c4.md` (§5.1): login e cadastro passam a ser feitos entre SPA e Keycloak, e o IAM deixa de orquestrá-los.

Fora do escopo: renovação do access token, refresh token no Redis e logout (US-13); validação de JWT no gateway e nos demais serviços, respostas 403 por papel e ocultação de menus por papel (US-14); organizadores (US-15); listagem, papéis e bloqueio de usuários (US-16); auditoria de credenciais (US-17); `docker-compose.yml` (US-09).

## Capabilities

### New Capabilities

- `autenticacao`: como uma pessoa obtém identidade na plataforma: autocadastro com papel Cliente, login OIDC com PKCE, erro genérico para credenciais inválidas e sessão da SPA a partir dos tokens recebidos. A US-13 vai estender esta capability com renovação e logout.
- `perfil-usuario`: o perfil local do usuário no IAM (`USUARIO`), ligado à conta do Keycloak pelo `sub` do JWT, e sua consulta pelo próprio usuário. A US-16 vai estender esta capability com busca, papéis e bloqueio.

### Modified Capabilities

- `spa-base`: o requisito "Rotas iniciais" ganha `/perfil` e `/auth/callback`, o requisito "Layout comum" passa a mostrar o nome do usuário autenticado, com link para `/perfil`, no lugar do link "Entrar", e entra o requisito novo "Página de perfil".
- `pipeline-ci`: o requisito "Execução só dos componentes alterados" passa a contar o realm do Keycloak (`infra/keycloak/`) como arquivo do IAM. O realm agora é entrada de um teste do IAM (`KeycloakRealmIT`), e uma mudança só nele precisa rodar esse teste.

## Impact

- **Infraestrutura:** `infra/keycloak/eventflow-realm.json` (novo nesta branch, igual ao da US-09 exceto `registrationAllowed` e `registrationEmailAsUsername`).
- **IAM (`services/iam`):** dependências do Spring Security OAuth2 Resource Server, novas variáveis obrigatórias `KEYCLOAK_ISSUER_URI` e `KEYCLOAK_JWK_SET_URI` (mesmos nomes do compose da US-09), migração `V2__usuario.sql` e código nas camadas `domain`, `application`, `persistence`, `api` e `config`.
- **API:** nova rota `GET /api/iam/me`, que exige token. O gateway já roteia `/api/iam/**` e preserva `Authorization`, então não muda.
- **SPA (`frontend`):** dependência `oidc-client-ts`, variáveis de build `VITE_OIDC_AUTHORITY` e `VITE_OIDC_CLIENT_ID` com padrões para o ambiente local, novas páginas e testes.
- **Documentos:** `docs/arquitetura-c4.md` §5.1, `services/iam/README.md`, `frontend/README.md`.
- **Pipeline:** em `.github/workflows/ci.yml`, o filtro do IAM passa a incluir `infra/keycloak/**`, e `docs/pipeline-desenvolvimento.md` registra isso. A mudança na spec `pipeline-ci` (US-10) deve ser revisada por quem cuidou da pipeline.
- **Outras histórias:** depende do realm da US-09. Depois do merge do PR #14, a branch é rebaseada sobre `develop`. A US-13 herda o refresh token que o Keycloak entrega à SPA e decide como levá-lo ao Redis.
