# Tasks

Os grupos 1 a 4 correspondem aos itens do checklist `Tasks` do cartão no Trello (US-12.1 a US-12.4), indicados entre parênteses. As decisões citadas (D1 a D8) estão em `design.md`.

## 1. Realm do Keycloak (US-12.1 e US-12.2)

- [x] 1.1 Trazer `infra/keycloak/eventflow-realm.json` sem alteração com `git checkout origin/chore/US-09-docker-compose -- infra/keycloak/eventflow-realm.json`, em commit próprio (D6). Verificar com `git diff origin/chore/US-09-docker-compose -- infra/keycloak/eventflow-realm.json`, que deve sair vazio
- [x] 1.2 Habilitar no realm `registrationAllowed`, `registrationEmailAsUsername` e a internacionalização com `defaultLocale` `pt-BR` (D1), em commit separado. Verificar que o JSON é válido (`python3 -m json.tool`) e que o diff mexe só nesses atributos
- [x] 1.3 Criar em `services/iam` o `KeycloakRealmIT` (D7): Keycloak 26.8.2 em Testcontainers com o realm montado. Cenários: cadastro pelo formulário gera usuário com papel `CLIENTE` e sem `ORGANIZADOR`, `OPERADOR` nem `ADMIN`; e-mail repetido é recusado sem criar conta; login com code challenge S256 e troca com code verifier devolve access token `RS256` com o `iss` do realm e `realm_access.roles` contendo `CLIENTE`; e-mail inexistente e senha errada exibem a mesma mensagem. Verificar com `./mvnw verify -Dit.test=KeycloakRealmIT`
- [x] 1.4 Acrescentar ao `KeycloakRealmIT` o caso que estoura o limite de tentativas da proteção contra força bruta e compara a mensagem com a de credenciais inválidas. Se divergir, ajustar a configuração de brute force no realm e registrar no `design.md`. Verificar com o mesmo comando
- [x] 1.5 Documentar em `infra/keycloak/README.md` (arquivo novo, porque o `infra/README.md` é reescrito pelo PR #14) o que a US-12 configura no realm e como subir só o Keycloak por `docker run`. Verificar executando o comando documentado e abrindo `http://localhost:8180/realms/eventflow/account`

## 2. Perfil do usuário no IAM (base para US-12.4)

- [x] 2.1 Adicionar ao `services/iam/pom.xml` os starters `spring-boot-starter-security-oauth2-resource-server` e `spring-boot-starter-security-oauth2-resource-server-test`. Verificar com `./mvnw -B compile`
- [x] 2.2 Configurar `issuer-uri`/`jwk-set-uri` a partir de `KEYCLOAK_ISSUER_URI`/`KEYCLOAK_JWK_SET_URI`, incluí-las em `RequiredEnvironmentVariables` e `.env.example`, e criar `config/SecurityConfig` (D4). Atualizar `RequiredEnvironmentVariablesTest` e `BaseServiceIT` para fornecer as novas variáveis. Verificar com `./mvnw verify`: os cenários de `servico-base`, inclusive health público, continuam passando
- [x] 2.3 Criar `V2__usuario.sql` (D5). Verificar com um IT que a tabela existe após a subida e que `keycloak_id` e `email` são únicos
- [x] 2.4 Implementar em `domain` `Usuario`, `EstadoUsuario` e `Papel` (com o filtro dos papéis da plataforma), com testes unitários. Verificar com `./mvnw test`, com `ArchitectureTest` verde e cobertura do `domain` ≥ 70% no relatório do JaCoCo
- [x] 2.5 Implementar `application/UsuarioService` e a porta `UsuarioRepository`, com teste unitário (Mockito) de criação e de atualização. Verificar com `./mvnw test`
- [x] 2.6 Implementar `persistence/JdbcUsuarioRepository` com upsert por `keycloak_id`. Verificar com um IT em Testcontainers: duas sincronizações do mesmo `sub` deixam uma única linha com o mesmo `id` e `criado_em`, e a segunda atualiza o nome
- [x] 2.7 Implementar `api/PerfilController` (`GET /api/iam/me`) e um teste `@WebMvcTest` com `jwt()` cobrindo o mapeamento de `sub`, `name`, `email` e papéis, e a omissão de `offline_access` e `default-roles-eventflow`. Verificar com `./mvnw test`
- [x] 2.8 Criar o `PerfilIT` (D7) com servidor JWKS de teste e os cenários de `perfil-usuario`: primeiro acesso cria o perfil, chamadas repetidas não duplicam, nome alterado é atualizado, e sem token, token expirado, token de outra chave e token de outro emissor respondem `401` sem gravar nada. Verificar com `./mvnw verify`
- [x] 2.9 Atualizar `services/iam/README.md` com as novas variáveis, a rota `/api/iam/me` e como gerar um token local para testá-la. Verificar com `./mvnw -B spotless:check checkstyle:check verify` completo

## 3. Login OIDC + PKCE na SPA (US-12.3)

- [x] 3.1 Instalar `oidc-client-ts@3.5.0` (versão travada no `package-lock.json`, com `^` no `package.json` como as demais dependências) e criar `src/auth/config.ts` com `VITE_OIDC_AUTHORITY` e `VITE_OIDC_CLIENT_ID` e os padrões locais. Documentar em `frontend/.env.example` e declarar os tipos em `vite-env.d.ts`. Verificar com `npm run build`
- [x] 3.2 Criar `src/auth/AuthProvider.tsx` e `useAuth()` (D2, D3): `user` nulo com token expirado, `login(returnTo)`, `register(returnTo)` com `prompt=create` e `accessToken`, com `UserManager` injetável. Envolver o router em `main.tsx`. Verificar com teste Vitest usando `UserManager` real e metadados fixos: a URL de autorização contém `response_type=code`, `client_id=eventflow-spa`, `code_challenge` e `code_challenge_method=S256`
- [x] 3.3 Confirmar no Keycloak local que `prompt=create` abre o formulário de cadastro. Se não abrir, trocar `register` para o endpoint `/registrations` e registrar a escolha no `design.md`. Verificado pelo `KeycloakRealmIT` e pelo Keycloak do item 1.5 com o `redirect_uri` da SPA (`kc-register-form`); o endpoint `/registrations` não foi necessário
- [x] 3.4 Criar a rota `/auth/callback` com `signinRedirectCallback()`, navegação para o `returnTo` (ou `/` quando ele é `/login` ou está ausente) e, em erro ou `state` desconhecido, ida para `/login` com "Não foi possível entrar. Tente novamente.". Verificar com testes Vitest de sucesso com retorno à origem, `/login` → `/`, parâmetro `error` e `state` desconhecido
- [x] 3.5 Testar a sessão: com usuário guardado não expirado, a SPA aparece autenticada após remontar (equivalente a recarregar); com token expirado, aparece não autenticada e não envia `Authorization`. Verificar com `npm test`

## 4. Telas de cadastro, login e perfil (US-12.4)

- [x] 4.1 Substituir a `LoginPage` provisória por uma com os botões "Entrar" e "Criar conta", que chamam `login`/`register` com a página de origem, e a mensagem de falha quando houver. Verificar com teste Vitest dos dois botões
- [x] 4.2 Criar a página `/perfil` ("Meu perfil"): autenticado, chama `api.request('/api/iam/me')` com `Authorization: Bearer` e exibe nome, e-mail, papéis e data de criação; sem sessão, mostra o convite com "Entrar" sem chamar a API; em falha, exibe "Não foi possível carregar o perfil.". Verificar com testes Vitest dos três cenários de "Página de perfil", com `fetch` falso
- [x] 4.3 Alterar o `Layout.tsx`: o último link mostra "Entrar" (`/login`) ou o nome do usuário (`/perfil`). Atualizar `routes.test.tsx` com as rotas `/perfil` e `/auth/callback` e os dois cenários de cabeçalho. Verificar com `npm run lint && npm test && npm run build`
- [x] 4.4 Atualizar `frontend/README.md` com as variáveis OIDC e como testar o login localmente. Verificar seguindo o roteiro do README

## 5. Documentação e verificação ponta a ponta

- [x] 5.1 Atualizar `docs/arquitetura-c4.md` §5.1 (D8.1): descrições do Controlador de Autenticação e do Serviço de Autenticação e Sessão, e o login e o cadastro entre a SPA e o Keycloak. Verificar que as linhas da tabela de componentes continuam citando US-12 e US-13 corretamente e que os links do documento funcionam
- [x] 5.2 Roteiro manual com Keycloak, PostgreSQL e IAM locais e a SPA em `npm run dev`: criar conta, voltar autenticado, ver o nome no cabeçalho, abrir `/perfil` e conferir a linha em `iam_db.usuario`; no DevTools, conferir `code_verifier` na troca do código e decodificar o access token; testar e-mail inexistente e senha errada. Registrar o resultado na descrição do PR
- [x] 5.3 Rodar `openspec validate us-12-cadastro-e-login --strict` e as verificações completas do IAM (`./mvnw -B spotless:check checkstyle:check verify`) e da SPA (`npm run lint && npm test && npm run build`), todas passando
- [x] 5.4 Incluir `infra/keycloak/**` no filtro do IAM em `.github/workflows/ci.yml`, para que uma mudança só no realm rode o `KeycloakRealmIT` (delta em `pipeline-ci`), e citar o realm em `docs/pipeline-desenvolvimento.md`. Verificado com o YAML válido, com o padrão casando `infra/keycloak/eventflow-realm.json` e não o resto de `infra/` (picomatch, como o `dorny/paths-filter`), e com `scripts/ci-components.sh '["iam"]'` incluindo o IAM nos testes de integração

## Workflow follow-up

- Arquivar a mudança com `/opsx:archive` na própria branch, como último commit antes de pedir revisão (specs consolidadas em `openspec/specs/` e mudança em `changes/archive/`).
- Feito: rebase sobre `origin/develop` depois do merge do PR #14 (US-09). O commit do item 1.1 ficou vazio e foi descartado, e os conflitos em `services/iam/README.md` e `.env.example` foram resolvidos.
- Feito: corrigidas no `infra/README.md` (vindo da US-09) e na descrição do cliente `eventflow-iam` no realm as menções a cadastro e login pelo IAM (D8.1), com aviso para recriar os volumes de quem já tinha o realm antigo.
- Abrir o PR para `develop` com o template do repositório e o link do cartão. Registrar a branch e o PR no cartão do Trello e marcar os itens US-12.1 a US-12.4 do checklist.
