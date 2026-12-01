# Design

## Context

Motivação e escopo em `proposal.md`; requisitos nos deltas de `specs/autenticacao`, `specs/spa-base` e `specs/api-gateway`.

Estado atual que molda a abordagem (`develop` após a US-12):

- **SPA:** `oidc-client-ts` (`UserManager`) faz o redirect PKCE e a troca do código no endpoint de token do Keycloak, e guarda o `User` em `sessionStorage` (`frontend/src/auth/config.ts`, `AuthProvider.tsx`). Com `automaticSilentRenew: false`, o usuário vira não autenticado quando o token expira. O `PerfilPage` chama `api.request` com `Authorization` montado à mão. O cliente base (`frontend/src/api/client.ts`) não conhece autenticação.
- **IAM:** resource server stateless (`config/SecurityConfig`), `RequiredEnvironmentVariables` sem padrões, camadas verificadas pelo `ArchitectureTest`, e `PerfilIT` com um JWKS falso servido por `com.sun.net.httpserver`. O `KeycloakRealmIT` sobe o Keycloak 26.8.2 e percorre os formulários por HTTP.
- **Compose:** o IAM já recebe `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`, `KEYCLOAK_URL=http://keycloak:8080`, `KEYCLOAK_CLIENT_ID=eventflow-iam` e `KEYCLOAK_CLIENT_SECRET` ("Reserved: US-12 to US-16"). O `iss` dos tokens é `http://localhost:8180/realms/eventflow` (`KC_HOSTNAME`), e a rede interna alcança o Keycloak em `keycloak:8080`.
- **Realm:** `eventflow-spa` é público, com PKCE S256 e redirects para `localhost:3000/*` e `localhost:5173/*`. Não declara tempos de vida, então valem os padrões do Keycloak (access token 300 s, inatividade 30 min, duração máxima 10 h).
- **Gateway:** `globalcors` com origens explícitas (`CORS_ALLOWED_ORIGINS`), sem credenciais. SPA (`localhost:5173`/`3000`) e gateway (`localhost:8080`) são origens diferentes, mas o mesmo *site*, então um cookie `SameSite=Strict` é enviado em `fetch` com `credentials: 'include'`.

## Goals / Non-Goals

**Goals:**

- O refresh token do Keycloak nunca chega ao navegador. A revogação no Redis é a única forma de renovar, e a SPA não consegue contorná-la falando direto com o Keycloak.
- Cobrir cada cenário com teste automatizado, incluindo um fluxo de ponta a ponta com Keycloak, Redis e IAM reais.
- Não mexer no que a US-12 entregou além do necessário: cadastro, telas, `/api/iam/me` e validação do JWT continuam iguais.

**Non-Goals:**

- Filtro de JWT no gateway e regras por papel (US-14).
- Índice de sessões por usuário para revogar todas no bloqueio (US-16). A chave por sessão já permite isso depois, com um conjunto `iam:sessoes:<sub>`.
- Registro de `LOGIN`/`LOGOUT` em `AUDITORIA_CREDENCIAL` (US-17).
- Back-channel logout do Keycloak (sessões encerradas pelo console do Keycloak caem na próxima renovação, que recebe `invalid_grant`).

## Decisions

### D1. Token handler no IAM (caminho C da US-12)

O callback da SPA manda `code`, `codeVerifier` e `redirectUri` ao IAM. O IAM chama o endpoint de token do Keycloak, grava o refresh token no Redis e devolve à SPA o access token no corpo e um valor opaco em cookie. Escolha confirmada com o usuário.

*Alternativas descartadas:* token opaco no corpo, guardado em `sessionStorage` (exposto a XSS, que é o risco que a US-12 deixou registrado para a US-13 rever); SPA continuar com o refresh do Keycloak e o IAM manter só um registro do hash (a SPA poderia renovar direto no Keycloak, já que `eventflow-spa` é público, o que tornaria a revogação no Redis decorativa).

### D2. Troca feita como `eventflow-spa`, que continua público

O código é emitido para o cliente que iniciou o login, então a troca e as renovações usam `client_id=eventflow-spa`, sem segredo. A nova variável `KEYCLOAK_SPA_CLIENT_ID` existe porque `KEYCLOAK_CLIENT_ID` já é o `eventflow-iam` da Admin API (US-15/16). O endpoint de token e o de logout são derivados de `KEYCLOAK_URL` mais o caminho do `KEYCLOAK_ISSUER_URI` (`/realms/eventflow`) mais `/protocol/openid-connect/{token,logout}`. Isso evita mais duas variáveis e segue o mesmo raciocínio do `jwk-set-uri` (endereço interno, emissor público).

*Alternativa considerada:* tornar `eventflow-spa` confidencial, com o segredo só no IAM. Fecha a brecha de um XSS trocar o código direto no Keycloak durante o callback. Mas exige mudar o realm, os testes de PKCE da US-12 (que trocam o código como cliente público) e acrescentar um segredo. Fica registrado como endurecimento futuro.

### D3. Valor opaco, hash e rotação atômica

- **Valor do cookie:** 32 bytes de `SecureRandom` em Base64 URL-safe. **Chave:** `iam:refresh:<SHA-256 hex do valor>`. **Valor da chave:** JSON `{refreshToken, sub}` (`sub` serve à US-16).
- **TTL:** `refresh_expires_in` da resposta do Keycloak, que já é o menor entre a inatividade e a duração máxima restante da sessão. O `Max-Age` do cookie é o mesmo valor.
- **Renovação:** retirada atômica da chave antiga: um script Lua faz `GET`, `PTTL` e `DEL` de uma vez, como um `GETDEL` que também devolve o TTL restante. Só uma requisição consegue reivindicar o valor. Se não houver chave, responde `401`. Se houver, chama o Keycloak com o refresh token. Com sucesso, grava a nova chave (`SET … EX`) com o novo refresh token que o Keycloak devolve. Com `invalid_grant`, responde `401`. Se o Keycloak estiver fora do ar ou responder `5xx`, devolve a chave antiga com o TTL restante (`SET NX`) e responde `503`, para que uma indisponibilidade passageira não derrube a sessão.
- **Logout:** a mesma retirada atômica, depois o `logout` do Keycloak com o refresh token (encerra a sessão SSO, e o próximo "Entrar" pede senha). Uma falha no Keycloak é registrada em log e não muda a resposta `204`: a chave já sumiu, então a renovação pelo EventFlow já está revogada.

O hash fica no `domain` (`java.security` é Java puro). O `domain` também traz o valor `TokenSessao` (gerar, derivar a chave) e `Sessao` (refresh token, `sub`, validade positiva).

### D4. Camadas e nomes

| Pacote | Classe | Papel |
|---|---|---|
| `domain` | `TokenSessao`, `Sessao` | Valor opaco e seu hash; dados da sessão e validação da validade |
| `application` | `SessaoService` (`start`, `renew`, `end`), portas `SessaoRepository` e `IdentityProvider`, exceções `InvalidSessionException` e `IdentityProviderUnavailableException` | Orquestra rotação e revogação |
| `persistence` | `RedisSessaoRepository` (`StringRedisTemplate`: `SET EX`, `SET NX EX` e o script Lua de retirada) | Implementa `SessaoRepository` |
| `keycloak` (novo) | `KeycloakIdentityProvider` (`RestClient`, `application/x-www-form-urlencoded`) | Implementa `IdentityProvider`; traduz `invalid_grant` e falhas de rede |
| `api` | `SessaoController`, `SessaoCookie` | Rotas, cookie e mapeamento de exceções para `400`/`401`/`503` |
| `config` | `SecurityConfig`, `RequiredEnvironmentVariables` | Cadeia de segurança própria para `/api/iam/sessao/**`, sem resource server (um `Authorization` vencido não bloqueia a renovação); novas variáveis obrigatórias |

O pacote `keycloak` ganha `package-info.java` e uma regra no `ArchitectureTest`: não depende de `api`, `persistence`, `messaging` nem `workers`, e esses não dependem dele. Termos de domínio ficam em português (`Sessao`, rota `/sessao`), o resto em inglês, conforme a convenção.

### D5. Cookie e segurança das rotas de sessão

`eventflow_sessao=<valor>; HttpOnly; SameSite=Strict; Path=/api/iam/sessao; Max-Age=<ttl>`, mais `Secure` quando `SESSAO_COOKIE_SECURE=true` (padrão `false`, porque o ambiente local é HTTP; deve ser ligado atrás de HTTPS). Apagar o cookie é `Max-Age=0` com o mesmo caminho.

As rotas de sessão autenticam pelo cookie e não exigem bearer: a renovação é chamada justamente quando o access token expirou. O CSRF continua desligado. As rotas são `POST`/`DELETE` com corpo JSON ou sem corpo. `SameSite=Strict` impede o envio do cookie a partir de outro site, e o CORS só libera credenciais para as origens configuradas. O pior caso, um logout forçado vindo de outro site, já é barrado pelo `SameSite`.

### D6. Configuração do IAM

- `spring-boot-starter-data-redis` (Lettuce). Propriedades `spring.data.redis.{host,port,password}` a partir de `REDIS_*`.
- `RequiredEnvironmentVariables.NAMES` ganha `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`, `KEYCLOAK_URL` e `KEYCLOAK_SPA_CLIENT_ID`.
- O health do Redis entra no `/actuator/health`, porque sem Redis ninguém consegue iniciar nem renovar sessão. Os testes que verificam o health (`BaseServiceIT`) passam a subir também um Redis.
- `RestClient` com timeouts curtos (conexão 2 s, leitura 5 s), para a renovação não ficar presa num Keycloak lento.
- `docker-compose.yml`: `KEYCLOAK_SPA_CLIENT_ID: eventflow-spa` no serviço `iam`, e o comentário "Reserved" atualizado. `services/iam/.env.example` com as novas variáveis.

### D7. Realm

`accessTokenLifespan: 300`, `ssoSessionIdleTimeout: 1800` e `ssoSessionMaxLifespan: 36000` explícitos em `infra/keycloak/eventflow-realm.json`. São os padrões atuais, agora declarados, para que o critério 1 não dependa da versão do Keycloak e o teste possa afirmar o valor.

### D8. SPA

- **OIDC:** `UserManager` dá lugar a `OidcClient`, do mesmo pacote. `createSigninRequest` monta a URL de autorização e guarda `state` e `code_verifier` no `stateStore` (continua em `sessionStorage`, e não é token). A navegação usa um `navigate(url)` injetável, como os testes já fazem. No callback, `readSigninResponseState(url, true)` valida e consome o `state` e devolve `code` e `code_verifier`. A SPA não chama mais o endpoint de token. `login`, `register` (`prompt=create`) e o `returnTo` no `state` continuam como na US-12.
- **Estado:** o `AuthProvider` mantém `{accessToken, expiresAt, name}` só em memória. O nome sai das claims do access token (`name`, `preferred_username`, `email`, na ordem de hoje), lidas sem validar assinatura: só servem para exibição, e quem valida é o servidor.
- **Restauração:** ao montar, o provider chama a renovação. `user` fica `undefined` enquanto ela não responde, e vira `null` no `401`.
- **Renovação:** um único `renew()` por aba (single-flight: chamadas simultâneas compartilham a mesma promessa) e um temporizador em `expiresIn − 30 s`. Se a renovação responder `401`, o provider tenta mais uma vez antes de deslogar (ver Riscos, corrida entre abas).
- **Chamadas autenticadas:** o contexto expõe `authRequest<T>(path, options)`, que põe o `Authorization`, chama o `api.request` base e, num `ApiError` `401`, chama `renew()` e repete uma vez. O `PerfilPage` passa a usá-lo. O `client.ts` base não muda, e as chamadas de sessão usam um cliente com `credentials: 'include'`. Por isso o base ganha a opção `credentials` em `RequestOptions`, sem mudar o comportamento padrão.
- **Sair:** `logout()` no contexto chama `DELETE /api/iam/sessao` (ignorando falha), limpa o estado e cancela o temporizador. O botão "Sair" fica no `Layout`.

### D9. Gateway

`allow-credentials: true` no `globalcors`. `allowed-origins` já é uma lista explícita, o que o Spring exige com credenciais. Não há outra mudança: o `Set-Cookie` passa pelo gateway sem tratamento, e o caminho não é reescrito, então o `Path=/api/iam/sessao` coincide nos dois lados.

### D10. Estratégia de testes por cenário

| Cenários | Teste |
|---|---|
| `TokenSessao`, `Sessao` | Unitários de `domain` (hash estável, valores distintos, validade positiva) |
| Rotação, `401`, `503` com restauração, logout idempotente | `SessaoServiceTest` com dublês das portas |
| Status, corpo, atributos do cookie, `400` | `SessaoControllerTest` (`@WebMvcTest`) |
| US-13.5: chave com TTL, hash sem valor em claro, rotação remove a chave anterior, reutilização → `401`, logout → renovação `401`, TTL esgotado → `401`, provedor recusa → `401` | `SessaoIT`: Redis `redis:8.10-alpine` e PostgreSQL em Testcontainers, IAM real, e um Keycloak falso (`com.sun.net.httpserver`, no padrão do `PerfilIT`) servindo `token` e `logout` com respostas controladas pelo teste |
| Access token de 300 s, troca pelo IAM com o verifier, logout encerra a sessão no Keycloak e o próximo login pede senha | `SessaoKeycloakIT`: Keycloak 26.8.2, Redis e PostgreSQL reais. Reaproveita a navegação por formulários do `KeycloakRealmIT`, extraída para um auxiliar de teste |
| CORS com credenciais | Novo caso em `services/gateway/.../RoutingTest` |
| Callback, restauração, renovação por tempo e por `401`, single-flight, falha → não autenticado, "Sair", tokens fora do storage | Vitest, com `OidcClient` real e metadados fixos (como `REALM_METADATA`) e `fetch` falso |
| Cabeçalho com "Sair" | Vitest no padrão de `routes.test.tsx` |

Os testes de IAM que só sobem o contexto (`PerfilIT`, `RequiredEnvironmentVariablesTest`) recebem as variáveis novas. Os que verificam o health recebem um Redis.

## Risks / Trade-offs

- [Corrida de rotação entre abas: duas abas renovam ao mesmo tempo, e o `GETDEL` deixa uma delas sem chave] → O cookie é compartilhado entre abas, então a aba perdedora já tem o valor novo no navegador. A segunda tentativa de renovação (D8) passa. O custo é uma chamada extra quando a sessão foi de fato revogada.
- [Troca do código pela rede interna (`keycloak:8080`) com um código emitido no endereço público (`localhost:8180`)] → Com `KC_HOSTNAME` fixo, o Keycloak trata as duas como o mesmo realm e mantém o `iss` público. O `SessaoKeycloakIT` exercita a troca por um endereço diferente do emissor, e a verificação de ponta a ponta no compose confirma.
- [Refresh token do Keycloak em claro no Redis] → O Redis tem senha. No compose, a porta 6379 é publicada no host só para desenvolvimento; num ambiente real, o Redis fica restrito à rede interna. A chave é o hash do valor do cookie, então quem lê o Redis não consegue se passar pela sessão pelo EventFlow. Com o refresh token, porém, conseguiria renovar direto no Keycloak, porque `eventflow-spa` é público. Endurecimento futuro em D2.
- [XSS durante o callback poderia trocar o código direto no Keycloak] → Mesmo risco da US-12 (cliente público). A SPA não renderiza HTML externo. Endurecimento em D2.
- [Redis fora do ar derruba o login e o `/actuator/health` do IAM] → Esperado: a sessão depende do Redis. O compose já espera o Redis saudável antes do IAM.
- [Perder o Redis (sem AOF) desloga todos] → O compose usa `--appendonly yes`. De todo modo, o modelo de dados §10 aceita: o usuário só faz login de novo.
- [`SESSAO_COOKIE_SECURE=false` por padrão] → Necessário em HTTP local. Fica documentado no README do IAM que deve ser `true` atrás de HTTPS.
- [A US-14 pode, ao validar o JWT no gateway, bloquear `/api/iam/sessao/**`] → Registrado na proposta e no README do IAM: essas rotas não usam bearer.

## Migration Plan

- Não há migração de banco. Ao entrar em produção, as sessões da US-12 (tokens em `sessionStorage`) são ignoradas, e cada usuário faz login de novo uma vez.
- Ordem: o gateway (CORS) e o IAM (rotas) podem ir no mesmo PR que a SPA. A SPA nova depende dos dois.
- Reversão: revert do PR. As chaves `iam:refresh:*` expiram sozinhas pelo TTL.
