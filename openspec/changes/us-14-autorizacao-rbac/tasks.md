# Tasks

Os grupos seguem o checklist `Tasks` do cartão no Trello (US-14.1 a US-14.5), indicado entre parênteses. As decisões citadas (D1 a D8) estão em `design.md`.

## 1. IAM (US-14.3 e US-14.5)

- [x] 1.1 Copiar `e2-shared/SecurityConfig.java` para `services/iam/src/main/java/br/pucrs/eventflow/iam/config/SecurityConfig.java` com `cp`, sem outra edição (D4). Verificar com `diff` vazio contra o arquivo compartilhado
- [x] 1.2 Criar `AdminAuthorizationIT` no IAM (D8): sem token `401`; `CLIENTE`, `ORGANIZADOR`+`OPERADOR` e token sem papéis `403`; `ADMIN` nem `401` nem `403`; token expirado, de outra chave e de outro emissor `401`. Verificar com `./mvnw -B spotless:check checkstyle:check verify` no IAM

## 2. Inventário (US-14.3 e US-14.5)

- [x] 2.1 Acrescentar ao `SecurityConfig` do Inventário as regras `/api/inventario/admin/**` → `ADMIN` e `/api/inventario/operador/**` → `OPERADOR` (D1) e atualizar o Javadoc. Verificar com `AuthorizationIT` (tarefa 2.2)
- [x] 2.2 Criar `AuthorizationIT` no Inventário com a matriz: sem token e tokens rejeitados `401`; papel insuficiente `403` em `admin/`, `organizador/` e `operador/` (inclusive `ADMIN` em `operador/` e token sem papéis); papel certo passa; rota sem prefixo aceita `CLIENTE`; saúde e catálogo sem token `200`
- [x] 2.3 Criar `PropriedadeEventoIT` (D5): um intruso `ORGANIZADOR` chama `PUT` do evento, `/publicar`, `/encerrar`, `/cancelar`, `/imagem` (multipart válido), `PUT /mapa` e `POST`/`PUT`/`DELETE` de lote de um evento alheio e recebe `404` em todas, com evento, mapa e lotes intactos. Verificar com `./mvnw -B spotless:check checkstyle:check verify` no Inventário

## 3. Checkout, Emissão e Telemetria (US-14.1, US-14.3 e US-14.5)

- [x] 3.1 Checkout: dependências do resource server, `issuer-uri`/`jwk-set-uri` no `application.yaml`, as duas variáveis em `RequiredEnvironmentVariables` e `.env.example`, `config/SecurityConfig` com o conversor copiado do Inventário e a matriz (D2, D3); `BaseServiceIT` passa as novas variáveis; `AuthorizationIT` com a matriz. Atualizar o README do serviço. Verificar com `./mvnw -B spotless:check checkstyle:check verify`
- [x] 3.2 Emissão: o mesmo da 3.1. Verificar com `./mvnw -B spotless:check checkstyle:check verify`
- [x] 3.3 Telemetria: o mesmo da 3.1. Verificar com `./mvnw -B spotless:check checkstyle:check verify`

## 4. API Gateway (US-14.1 e US-14.5)

- [x] 4.1 Adicionar `spring-security-oauth2-jose`, configuração do decoder a partir de `KEYCLOAK_ISSUER_URI`/`KEYCLOAK_JWK_SET_URI` com padrões locais e o `JwtValidationFilter` global (D6): bearer válido segue, rejeitado `401` com `WWW-Authenticate`, JWKS inacessível `503`, sem bearer segue, `/api/iam/sessao/**` sem validação
- [x] 4.2 Criar `JwtValidationTest` (WireMock no JWKS e nos serviços): token válido chega ao Checkout com o mesmo `Authorization`; expirado, outra chave e outro emissor `401` sem chegar a nenhum serviço; sem token chega ao Inventário; renovação com token vencido chega ao IAM; `401` traz `Access-Control-Allow-Origin` e `Access-Control-Allow-Credentials` para a origem configurada; JWKS fora do ar `503` sem endereço interno (em `JwksUnavailableTest`). Ajustar o `RoutingTest` que envia `Authorization` para usar token válido. Atualizar o README e o `.env.example` do gateway. Verificar com `./mvnw -B spotless:check checkstyle:check verify`

## 5. SPA (US-14.4)

- [x] 5.1 `auth/roles.ts` (`Papel`, `rolesFromToken`, `requiredRole`, `canAccess`) e `roles` em `AuthUser`, lidos do access token a cada sessão (D7). Opção `roles` em `createTestAuth`, com os quatro papéis por padrão. Verificar com teste Vitest de `rolesFromToken` (papéis técnicos descartados, token sem claim) e de `requiredRole` (prefixo exato e parecido)
- [x] 5.2 `auth/RoleGuard.tsx` no `Layout` em volta do `<Outlet />` e menu filtrado por `canAccess`. Testes Vitest dos cenários da guarda (sem sessão, Cliente em `/organizador/eventos` sem chamar a API, `/admin/organizadores` sem `ADMIN`, `OPERADOR` em `/operador`, `/organizadores-parceiros`), do menu (sem sessão, Cliente, Cliente+Organizador, todos os papéis) e do papel novo após renovação
- [x] 5.3 `AdminPage` como hub com "Organizadores" (`/admin/organizadores`) e "Auditoria de credenciais" (`/admin/auditoria`); ajustar `routes.test.tsx` às páginas protegidas. Atualizar `frontend/README.md`. Verificar com `npm run lint && npx tsc -b && npm test && npm run build`

## 6. Documentação e verificação final (US-14.2)

- [x] 6.1 Atualizar só as linhas da US-14 em `docs/arquitetura-c4.md` (estado na §9, com a matriz papel × rota da D1 e a nota do gateway) e verificar que os links do documento continuam válidos
- [ ] 6.2 Rodar `openspec validate us-14-autorizacao-rbac --strict` e, de novo, as verificações completas de cada serviço alterado e da SPA, todas passando

## Workflow follow-up

- Arquivar a mudança com `openspec-archive-change` na própria branch, em commit próprio, antes de abrir o PR.
- Abrir o PR para `develop` com o template do repositório, apontando os conflitos esperados com US-15, US-17 e os PRs #28–#30.
