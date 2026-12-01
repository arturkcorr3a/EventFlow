# Proposal

## Why

A US-13 ([cartão no Trello](https://trello.com/c/DwjqBuLK/29-us-13-sess%C3%A3o-com-jwt-e-refresh-token-em-chave-valor)) pede que o usuário autenticado continue logado sem digitar a senha a cada poucos minutos e possa encerrar a sessão ao sair. Desde a US-12, a SPA troca o código PKCE direto com o Keycloak e guarda os tokens no `sessionStorage`. Quando o access token expira, o usuário volta a ser tratado como não autenticado. Não existe logout, e o Redis previsto para os refresh tokens (arquitetura C4 §5.1, modelo de dados §10) ainda não é usado.

Critérios de aceitação da história:

1. O access token tem vida curta (ex.: 5 minutos) e é renovado pelo refresh token sem ação do usuário.
2. Os refresh tokens ficam em armazenamento chave-valor (Redis) com TTL.
3. O logout revoga o refresh token; uma renovação posterior falha com 401.

## What Changes

- **IAM como dono da sessão.** A troca do código de autorização sai da SPA e passa para o IAM, que segue o caminho C sugerido no design da US-12 (D9). O login e o cadastro continuam nas páginas do Keycloak com PKCE. O IAM guarda o refresh token do Keycloak no Redis (`iam:refresh:<hash>`, com TTL igual à validade da sessão) e entrega à SPA o access token e um token de sessão opaco em cookie `HttpOnly`.
- **Novas rotas** `POST /api/iam/sessao` (inicia a sessão a partir do código), `POST /api/iam/sessao/renovacao` (renova o access token e rotaciona o token de sessão) e `DELETE /api/iam/sessao` (logout). As três autenticam pelo cookie, não pelo `Authorization`. Renovar uma sessão revogada, expirada ou desconhecida responde `401`.
- **Logout com revogação.** O logout apaga a chave no Redis e encerra a sessão no Keycloak.
- **Vida curta do access token.** O realm passa a declarar explicitamente 5 minutos de access token e os limites da sessão (inatividade e duração máxima), que hoje vêm dos padrões do Keycloak.
- **SPA.** O access token fica só em memória. A sessão é restaurada depois de um recarregamento por uma renovação. Um temporizador renova o token antes de ele expirar, e um `401` numa chamada autenticada provoca uma renovação e uma nova tentativa. O cabeçalho ganha a ação "Sair". **BREAKING** (comportamento): os tokens deixam o `sessionStorage`, e o requisito "Sessão da SPA" da US-12 é substituído.
- **Gateway.** O CORS passa a aceitar credenciais (cookies) das origens já configuradas.

Fora do escopo: validação de JWT no gateway e regras por papel (US-14; as rotas de sessão precisarão ficar fora do filtro de bearer); revogação das sessões no bloqueio de conta (US-16); auditoria de `LOGIN`/`LOGOUT` (US-17); tornar o cliente `eventflow-spa` confidencial (design, alternativas).

## Capabilities

### New Capabilities

Nenhuma. A US-12 criou `autenticacao` já prevendo que a US-13 a estenderia com renovação e logout.

### Modified Capabilities

- `autenticacao`: o requisito "Sessão da SPA" é substituído (a sessão sobrevive ao recarregamento e o access token expirado é renovado). Entram os requisitos "Início da sessão no IAM", "Validade dos tokens", "Renovação da sessão", "Refresh token em chave-valor", "Logout com revogação", "Renovação automática na SPA" e "Encerrar sessão na SPA". O cenário "Retorno com código de autorização" de "Login OpenID Connect com PKCE" passa a descrever a troca feita pelo IAM.
- `spa-base`: o requisito "Layout comum" ganha a ação "Sair" para o usuário autenticado.
- `api-gateway`: o requisito "Política de CORS" passa a permitir credenciais para as origens configuradas.

## Impact

- **IAM (`services/iam`):** dependência `spring-boot-starter-data-redis`. Novas variáveis obrigatórias `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` e `KEYCLOAK_URL`, que o compose já passa ao IAM, e `KEYCLOAK_SPA_CLIENT_ID`, que é nova no compose. Variável opcional `SESSAO_COOKIE_SECURE`. Código novo em `domain`, `application`, `persistence`, `api` e num adaptador do Keycloak. `SecurityConfig` libera `/api/iam/sessao/**`. O `/actuator/health` passa a incluir o Redis.
- **Realm (`infra/keycloak/eventflow-realm.json`):** `accessTokenLifespan`, `ssoSessionIdleTimeout` e `ssoSessionMaxLifespan` explícitos.
- **Gateway (`services/gateway`):** `allow-credentials` no `globalcors`.
- **SPA (`frontend`):** `AuthProvider`, contexto de autenticação, página de callback, cabeçalho e uma chamada autenticada com renovação. O cliente HTTP base continua igual.
- **Compose:** `KEYCLOAK_SPA_CLIENT_ID` no serviço `iam`.
- **Documentos:** `docs/arquitetura-c4.md` §5.1 (detalhar o fluxo, se divergir), `docs/modelo-dados-conceitual.md` §10 e §12 (refresh tokens deixam de ser "Não implementado"), `services/iam/README.md`, `frontend/README.md`.
- **Outras histórias:** a US-14 deve deixar `/api/iam/sessao/**` fora da exigência de bearer no gateway. A US-16 e a US-17 vão reaproveitar o caso de uso de sessão para revogar no bloqueio e registrar o logout.
