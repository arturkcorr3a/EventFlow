# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/autenticacao`, `specs/perfil-usuario` e no delta de `specs/spa-base`.

Estado atual que molda a abordagem:

- **`develop` (US-11):** `services/iam` é o esqueleto do modelo (Spring Boot 4.1, `spring-boot-starter-jdbc` com Flyway e **sem JPA**, `RequiredEnvironmentVariables`, `ArchitectureTest` com as regras de camadas, `BaseServiceIT` com Testcontainers). O gateway já roteia `/api/iam/**` e preserva `Authorization`. A SPA tem `/login` provisória, `Layout.tsx` com o link "Entrar" e o cliente `api` (`frontend/src/api/client.ts`), que aceita cabeçalhos por chamada.
- **PR #14 (US-09), ainda aberto:** traz `infra/keycloak/eventflow-realm.json` (realm `eventflow`, papéis `CLIENTE/ORGANIZADOR/OPERADOR/ADMIN`, papel padrão com `CLIENTE`, cliente público `eventflow-spa` com PKCE S256 e redirects para `localhost:3000/*` e `localhost:5173/*`, `bruteForceProtected`) e o `docker-compose.yml` com Keycloak 26.8.2 em `localhost:8180`, `KC_HOSTNAME=http://localhost:8180` e as variáveis `KEYCLOAK_ISSUER_URI`/`KEYCLOAK_JWK_SET_URI` já passadas ao IAM.
- Esta branch parte de `develop`, sem o PR #14.

## Goals / Non-Goals

**Goals:**

- Cobrir os três critérios da US-12 com testes automatizados, inclusive no nível do Keycloak, sem depender do `docker-compose.yml`.
- Não criar conflito com o PR #14 nem antecipar decisões das US-13 e US-14.

**Non-Goals:**

- Tema visual próprio das páginas do Keycloak (fica com o tema padrão, em português).
- Proteção de rotas da SPA por papel, filtro de JWT no gateway e mapeamento de papéis para authorities do Spring (US-14).
- Refresh token, renovação silenciosa e logout (US-13).

## Decisions

### D1. Cadastro e login nas páginas hospedadas pelo Keycloak

A SPA redireciona para o Keycloak tanto para entrar quanto para criar conta. O autocadastro é habilitado no realm (`registrationAllowed: true`), e o papel `CLIENTE` vem do `default-roles-eventflow` que a US-09 já definiu, então nenhum código atribui papel. Com `registrationEmailAsUsername: true`, o formulário pede só nome, sobrenome, e-mail e senha, e o login passa a ser por e-mail. O Keycloak já responde com a mesma mensagem para e-mail inexistente e senha errada, o que atende o critério 3 sem código nosso. Com `internationalizationEnabled` e `defaultLocale: pt-BR`, as páginas ficam em português, como os demais textos exibidos ao usuário.

*Alternativa descartada:* formulário de cadastro na SPA chamando `POST /api/iam/clientes`, com o IAM criando a conta pela Admin API do Keycloak. Daria controle visual total, mas duplica validação de senha e e-mail, exige tratar a atribuição de papel e a consistência entre IAM e Keycloak, e o login teria de ser no Keycloak de qualquer jeito por causa do PKCE (critério 2). Escolha confirmada com o usuário.

### D2. Fluxo PKCE na SPA com `oidc-client-ts`

`oidc-client-ts` 3.5 (`UserManager`) faz o fluxo de código com PKCE S256 por padrão, gera e valida `state` e `nonce` e troca o código no endpoint de token. Configuração: `authority` = `VITE_OIDC_AUTHORITY` (padrão `http://localhost:8180/realms/eventflow`), `client_id` = `VITE_OIDC_CLIENT_ID` (padrão `eventflow-spa`), `redirect_uri` = `<origin>/auth/callback`, `response_type: code`, `scope: openid profile email`, `automaticSilentRenew: false` e `userStore` em `sessionStorage`. O `returnTo` vai no `state` da requisição, e o callback navega para ele, ou para `/` quando o destino é `/login` ou está ausente.

"Criar conta" é o mesmo `signinRedirect` com `prompt=create`, parâmetro de cadastro do OIDC. O `KeycloakRealmIT` confirmou que o Keycloak 26.8.2 responde a ele abrindo o formulário de cadastro, então o endpoint `/registrations` não é necessário.

Os padrões das variáveis apontam para o ambiente local, então a SPA funciona com o compose da US-09 sem mudar o `docker-compose.yml`, o que evita conflito com o PR #14.

Um `AuthProvider` (contexto React) expõe `user` (nulo quando não há sessão ou o access token expirou), `login(returnTo)`, `register(returnTo)` e `accessToken`. O `UserManager` é criado fora dos componentes e injetado no provider, o que permite substituí-lo por um dublê nos testes.

*Alternativas descartadas:* `keycloak-js` acopla a SPA ao Keycloak e gerencia o próprio estado fora do React; implementar PKCE à mão (geração do verifier, troca de código, validação de `state`) é código de segurança sem ganho; `react-oidc-context` é uma camada fina que não compensa mais uma dependência.

### D3. Tokens em `sessionStorage`, sem renovação

O requisito "Sessão da SPA" pede que a sessão sobreviva a um recarregamento, o que descarta guardar só em memória. `sessionStorage` limita a sessão à aba e some ao fechá-la. A renovação fica desligada, e com o access token expirado o usuário passa a ser tratado como não autenticado. A US-13 substitui isso por renovação via refresh token.

### D4. IAM como resource server só para `/api/iam/me`

Dependências `spring-boot-starter-security-oauth2-resource-server` e, nos testes, `spring-boot-starter-security-oauth2-resource-server-test`. As versões vêm do parent 4.1. Propriedades:

```yaml
spring.security.oauth2.resourceserver.jwt:
  issuer-uri: ${KEYCLOAK_ISSUER_URI}
  jwk-set-uri: ${KEYCLOAK_JWK_SET_URI}
```

Com as duas definidas, o Spring busca as chaves no `jwk-set-uri` e valida o `iss` contra o `issuer-uri` **sem chamar o discovery na subida**, então o IAM sobe mesmo com o Keycloak fora do ar. O `iss` dos tokens é `http://localhost:8180/realms/eventflow` (`KC_HOSTNAME`), e as chaves vêm pela rede interna. As duas variáveis entram em `RequiredEnvironmentVariables`.

`config/SecurityConfig`: sessão stateless, CSRF desligado (API sem cookie), `/actuator/health` liberado e `anyRequest().authenticated()`. Não há regra por papel; a US-14 acrescenta as regras de papel e o conversor de authorities.

### D5. Perfil `USUARIO` sincronizado a partir do token

- **Migração `V2__usuario.sql`:** `usuario(id uuid PK, keycloak_id uuid NOT NULL UNIQUE, nome text NOT NULL, email text NOT NULL UNIQUE, estado text NOT NULL CHECK (estado IN ('ATIVO','BLOQUEADO')), criado_em timestamptz NOT NULL)`, conforme o modelo de dados §4. Sem valores padrão no banco: id e instante de criação nascem no domínio.
- **`domain`:** `Usuario` (record) e `EstadoUsuario`. `Usuario.create(keycloakId, nome, email, now)` gera o id, nasce `ATIVO` e valida os campos obrigatórios. `updateFromProvider(nome, email)` devolve a versão atualizada, preservando `id`, `estado` e `criadoEm`. A filtragem dos papéis da plataforma (`Papel.fromTokenRoles(Collection<String>)`) também fica no domínio, que é Java puro e testável. Os métodos ficam em inglês e os termos de domínio em português, conforme a convenção do projeto.
- **`application`:** `UsuarioService.syncProfile(keycloakId, nome, email)`, com `Clock` injetado (instante truncado em microssegundos, a precisão do PostgreSQL), e a porta `UsuarioRepository` (`findByKeycloakId`, `save`).
- **`persistence`:** `JdbcUsuarioRepository` com `JdbcClient` e `INSERT … ON CONFLICT (keycloak_id) DO UPDATE SET nome = EXCLUDED.nome, email = EXCLUDED.email RETURNING …`. Assim, dois primeiros acessos simultâneos do mesmo usuário não criam duplicata: o segundo recebe o id e o `criado_em` do primeiro.
- **`api`:** `PerfilController` (`GET /api/iam/me`) lê `sub`, `name` (com `preferred_username` como reserva), `email` e `realm_access.roles` do `Jwt`, chama o caso de uso e devolve `{ id, nome, email, estado, papeis, criadoEm }`. Além dos casos da spec, um token válido que não identifica uma pessoa (`sub` que não é UUID, como o de uma conta de serviço, ou token sem `email`) recebe `401` sem gravar nada, em vez de virar erro 500 na validação do domínio.

*Alternativa descartada:* criar o `USUARIO` no momento do cadastro, por um evento do Keycloak (SPI de event listener ou webhook). Exigiria código no Keycloak ou um consumidor só para isso. Criar no primeiro acesso é suficiente porque nenhum outro serviço lê `USUARIO`: eles usam o `sub` do JWT.

### D6. Realm copiado da US-09 em dois commits

O primeiro commit faz `git checkout origin/chore/US-09-docker-compose -- infra/keycloak/eventflow-realm.json`, com conteúdo idêntico. O segundo altera só os atributos da US-12 (`registrationAllowed`, `registrationEmailAsUsername`, internacionalização). Depois do merge do PR #14, o rebase sobre `develop` torna o primeiro commit vazio, e o segundo aplica limpo.

### D7. Estratégia de testes por cenário

| Cenários | Teste |
|---|---|
| `autenticacao`: cadastro, papel único, e-mail repetido, PKCE, erro genérico | `services/iam` → `KeycloakRealmIT`: Keycloak 26.8.2 em Testcontainers (`GenericContainer`, `start-dev --import-realm` com o arquivo do realm montado). O teste percorre os formulários por HTTP, com `java.net.http.HttpClient` e cookies: cadastro pelo fluxo de autorização, login com code verifier e challenge S256, troca do código, decodificação do access token (alg `RS256`, `iss`, `realm_access.roles`) e comparação da mensagem de erro entre e-mail inexistente e senha errada. Fica no IAM porque o IAM é o dono da identidade e já tem Testcontainers |
| `autenticacao`: falha no retorno, retorno à origem, sessão | Vitest na SPA, com `UserManager` real e metadados fixos (sem discovery) para verificar a URL de autorização (`code_challenge_method=S256`), e com dublê para callback, `state` inválido, expiração e `returnTo` |
| `perfil-usuario`: consulta, criação, atualização, 401 | Unitários de `domain` e `application`; `@WebMvcTest` com `jwt()` para o mapeamento das claims; `PerfilIT` com PostgreSQL em Testcontainers, IAM subindo com `KEYCLOAK_JWK_SET_URI` apontando para um servidor JWKS do próprio teste (`com.sun.net.httpserver` com chave RSA gerada pela Nimbus), assinando tokens válidos, expirados, de outra chave e de outro emissor |
| `spa-base`: rotas, cabeçalho, página de perfil | Vitest no padrão de `routes.test.tsx`, com `AuthProvider` de teste e `fetch` falso |

O `BaseServiceIT` e o `RequiredEnvironmentVariablesTest` do IAM passam a fornecer as duas novas variáveis.

### D8. Conflitos com a documentação (apontados, não resolvidos em silêncio)

1. **`docs/arquitetura-c4.md` §5.1** descreve o "Controlador de Autenticação" com rotas de cadastro e login, e o "Serviço de Autenticação e Sessão" coordenando o login no Keycloak. O realm da US-09 descreve o cliente `eventflow-iam` (direct access grants) como "login em nome da SPA". O critério 2 da US-12 e a D1 tiram o cadastro e o login do IAM. Esta mudança atualiza a §5.1: o controlador passa a expor o perfil (`/me`) e, na US-13, a sessão, e o login e o cadastro ficam entre a SPA e o Keycloak. O cliente `eventflow-iam` continua necessário para a Admin API (US-15 e US-16), mas o seu direct access grant deixa de ter uso previsto. A descrição no realm não é alterada aqui para não divergir do PR #14; a decisão fica registrada para a US-13 ou US-16.
2. **US-13 (refresh token no Redis):** no fluxo PKCE, o Keycloak entrega o refresh token diretamente à SPA, mas a US-13 pede refresh tokens no Redis (`iam:refresh:<hash>`) e revogação no logout. A US-12 não guarda nem usa o refresh token. A decisão é da US-13; a análise abaixo fica como ponto de partida.

### D9. Caminho sugerido para a sessão (US-13): IAM trocando o código

Três arranjos possíveis entre SPA, IAM e Keycloak:

| | A. SPA direto com o Keycloak (esta mudança) | B. Senha via IAM (password grant) | C. IAM troca o código (token handler) |
|---|---|---|---|
| PKCE (critério 2 da US-12) | Sim | Não, sem redirect nem código | Sim |
| Onde a senha é digitada | Página do Keycloak | SPA, repassada pelo IAM | Página do Keycloak |
| Onde fica o refresh token | Navegador | Navegador ou IAM | Redis, pelo IAM |
| Revogação no logout (US-13) | Pelo Keycloak, sem Redis | IAM | IAM + Redis |
| IAM vê falha de login (US-17) | Não | Sim | Não |

- **B fica descartado.** Não atende o critério 2, o password grant foi removido do OAuth 2.1 e a senha passaria pelo nosso backend, sem MFA nem as políticas do Keycloak.
- **A é a escolha da US-12.** Atende os três critérios sem antecipar a US-13.
- **C é o caminho sugerido para a US-13.** O login continua no Keycloak com PKCE, mas o callback da SPA envia `code` e `code_verifier` ao IAM em vez de ir ao endpoint de token do Keycloak. O IAM faz a troca, guarda o refresh token no Redis com TTL e devolve à SPA só o access token. Renovação e logout passam por ele, e o logout revoga a chave no Redis e no Keycloak.

Para essa migração custar pouco, a US-12 concentra no `AuthProvider` toda a interação com o endpoint de token (D2). Cadastro, telas, `/api/iam/me` e validação do JWT não mudam em C.

Em A e em C, a falha de login acontece na página do Keycloak, e o IAM não a vê. A auditoria de `FALHA_LOGIN` com IP (US-17) vai depender dos eventos do Keycloak (`LOGIN_ERROR`, lidos pela Admin API ou por um event listener), com `eventsEnabled` no realm.

## Risks / Trade-offs

- [Conta travada pela proteção contra força bruta pode exibir uma mensagem diferente de "credenciais inválidas" e revelar que o e-mail existe] → Verificado no `KeycloakRealmIT`: falhas seguidas travam a conta temporariamente, e a tentativa com a senha correta durante o travamento exibe a mesma mensagem de credenciais inválidas ("Nome de usuário ou senha inválida."). A configuração padrão de brute force do realm é suficiente.
- [O `CookieManager` do Java não reenvia por HTTP os cookies `Secure` que o Keycloak emite para `localhost`] → O `KeycloakRealmIT` usa um pote de cookies próprio. Navegadores reais aceitam esses cookies em `localhost`, então a SPA não é afetada.
- [O formulário de cadastro informa "e-mail já existe", o que revela a existência da conta] → É comportamento do cadastro, não do login, e o critério 3 trata só de credenciais inválidas. Fica registrado como limitação conhecida.
- [Tokens em `sessionStorage` ficam acessíveis a um XSS] → A SPA não renderiza HTML vindo de fora, e o access token tem vida curta. A US-13 revê o armazenamento quando introduzir o refresh token.
- [Dois PRs adicionam o mesmo arquivo de realm] → D6. Se o PR #14 mudar o realm antes do merge, o primeiro commit é refeito com a versão nova.
- [`KeycloakRealmIT` deixa o `./mvnw verify` do IAM mais lento (Keycloak leva cerca de 20 a 40 s para subir)] → Um único container por classe de teste, e todos os cenários de Keycloak na mesma classe.
- [O `sub` do Keycloak é UUID hoje, mas a especificação OIDC não garante isso] → `keycloak_id uuid` segue o modelo de dados. Se um dia o `sub` deixar de ser UUID, o controlador responde `401` em vez de corromper dados.

## Migration Plan

- A migração `V2__usuario.sql` só cria uma tabela nova e é aplicada pelo Flyway na subida. Para reverter, basta o revert do PR, e a tabela pode ser descartada sem impacto, porque nenhum outro serviço a lê.
- Ordem de integração: o PR #14 (US-09) entra primeiro. Esta branch é rebaseada sobre `develop` e o PR da US-12 é aberto em seguida.
