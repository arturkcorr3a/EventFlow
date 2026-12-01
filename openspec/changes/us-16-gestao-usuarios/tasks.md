# Tasks

Os grupos 1 a 3 correspondem ao item US-16.1 do checklist do cartão no Trello (API de listagem e alteração de papéis via Admin API do Keycloak), e o grupo 4 ao item US-16.2 (tela de gestão de usuários). As decisões citadas (D1 a D10) estão em `design.md`. Comandos Maven rodam em `services/iam`, e os do npm em `frontend/`.

## 1. Token comum da Admin API (refatoração)

- [x] 1.1 Extrair `keycloak/KeycloakAdminToken` (D7) e fazer `KeycloakEventSource` e `KeycloakRoleAdmin` usá-lo, mantendo os construtores com texto usados pelos testes. Verificar com `KeycloakAdminTokenTest` (client credentials com `kc-admin-api`, cache até 30 s antes de expirar, `forget`, segredo ausente, recusa, resposta sem token) e com `KeycloakRoleAdminTest`, `KeycloakEventSourceTest` e `ArchitectureTest` passando sem mudança (`./mvnw test`)

## 2. Regras de domínio e casos de uso (US-16.1)

- [x] 2.1 Implementar no `domain` `ContaUsuario`, `Papel.isManagedByAdmin()`, `GestaoConta` (`checkRoleChange`, `checkBlock`) e as exceções `PapelNaoGerenciavelException` e `PropriaContaException` (D3, D8). Verificar com `GestaoContaTest`, `ContaUsuarioTest` e `PapelTest`
- [x] 2.2 Criar a porta `UserDirectory`, `UsuarioRepository.updateEstado` e o `JdbcUsuarioRepository.updateEstado`. Verificar com `UsuarioPersistenceIT` (com e sem perfil; `./mvnw verify -Dit.test=UsuarioPersistenceIT`)
- [x] 2.3 Implementar `AdminUsuarioService` (buscar, atribuir e remover papel com a porta `RoleAdmin`, bloquear e desbloquear com Keycloak primeiro e compensação, D2, D4, D5) e `UsuarioNaoEncontradoException`. Verificar com `AdminUsuarioServiceTest` (Mockito): paginação e contagem zero; regras antes de qualquer chamada; `404`; ordem `setEnabled` → `logout` → banco; `503` sem gravar; compensação quando o banco falha; falha da compensação registrada sem esconder o erro original

## 3. Adaptador do Keycloak e API (US-16.1)

- [x] 3.1 Implementar `keycloak/KeycloakUserDirectory` (D2, D7). Verificar com `KeycloakUserDirectoryTest` contra um servidor HTTP local: `search` com cada palavra entre `*` e sem `*`/`"` do texto, `briefRepresentation`, `first`/`max`; `count`; papéis efetivos filtrados; nome a partir de nome e sobrenome ou do login; `find` com `404` vazio; `PUT` parcial de `enabled`; `logout`; `5xx`, conexão recusada e `401` (token descartado) → `IdentityProviderUnavailableException`
- [x] 3.2 Implementar `AdminUsuarioController`, `ContaUsuarioResponse` e `AdminUsuarioExceptionHandler` (D6). Verificar com `AdminUsuarioControllerTest` (`@WebMvcTest` com o `SecurityConfig`): `401`; `403` para `CLIENTE`, `OPERADOR` e `ORGANIZADOR` sem chamar o serviço; `400` para `page`, `size`, `busca` longa, papel desconhecido e UUID inválido; `422`; `409`; `404`; `503`; `200` com a página; `204` nas ações com o `sub` do token como autor
- [x] 3.3 Criar o `UsuarioKeycloakIT` (D10) com um auxiliar de teste que cria contas com nome e sobrenome escolhidos: busca por trecho, por nome e sobrenome e por e-mail com paginação; conta sem perfil; dar e tirar `OPERADOR` e `ADMIN` conferindo o token; `422` para `ORGANIZADOR` e `CLIENTE`; `409` da própria conta; `403` de não-admin; bloqueio recusa o login, faz a renovação da sessão responder `401` e marca `USUARIO.estado`; desbloqueio volta a aceitar login e a sessão antiga continua `401`; `ALTERACAO_PAPEL` e `BLOQUEIO` na auditoria e nada no desbloqueio. Verificar com `./mvnw verify -Dit.test=UsuarioKeycloakIT`
- [x] 3.4 Documentar as rotas, os erros, o efeito do bloqueio na sessão e a limitação do access token em `services/iam/README.md`, e as permissões da service account usadas pela US-16 em `infra/keycloak/README.md`. Verificar relendo as seções

## 4. Tela de gestão de usuários (US-16.2)

- [ ] 4.1 Criar `src/api/usuarios.ts` e a `UsuariosPage` (`/admin/usuarios`, logo após `/admin/organizadores` em `routes.tsx`) e o link "Usuários" no hub `AdminPage` (D9). Verificar com Vitest: sem sessão → "Entrar" sem chamar a API; busca com `busca` e `page=0` e o token; tabela com papéis e situação; "Próxima" com a mesma busca; botões conforme a conta; "Tornar Operador" chama o `PUT` e recarrega; "Bloquear" chama o `POST` e recarrega; `409 PROPRIA_CONTA` e `503` com mensagem e lista mantida; `403` → acesso negado sem ações; link do hub em `RoleGuard.test.tsx`. Rodar `npm run lint && npx tsc -b && npm test && npm run build`
- [ ] 4.2 Documentar a página em `frontend/README.md`. Verificar relendo a seção

## 5. Documentação e integração

- [ ] 5.1 Atualizar só as linhas da US-16 em `docs/arquitetura-c4.md` (controlador, serviço de sessão e situação) e `docs/modelo-dados-conceitual.md` (`USUARIO.estado`), apontando o conflito de D4. Verificar relendo as seções
- [ ] 5.2 Rodar `./mvnw -B spotless:check checkstyle:check verify` completo (cobertura do `domain` ≥ 70%) e `openspec validate us-16-gestao-usuarios --strict`

## Workflow follow-up

- Arquivar a mudança (`/opsx:archive`) na própria branch, antes do PR, num commit próprio.
- Abrir o PR para `develop` com o título `feat: US-16 gestão de usuários e papéis` e acompanhar o `ci-ok`.
- Marcar os itens US-16.1 e US-16.2 no cartão do Trello e registrar o link do PR (feito por uma pessoa).
