# Tasks

Os grupos 1 a 4 correspondem aos itens do checklist `Tasks` do cartão no Trello (US-15.1 a US-15.4), indicados entre parênteses. As decisões citadas (D1 a D10) estão em `design.md`. Comandos Maven rodam em `services/iam`, e os do npm em `frontend/`.

## 1. Entidade Organizador, CNPJ e banco (US-15.1)

- [x] 1.1 Implementar em `domain` o `Cnpj` (normalização, formato alfanumérico, dígitos verificadores, todos iguais), o `EstadoOrganizador`, o `Organizador` com `solicitar`, `aprovar` e `suspender` (D1, D2) e as exceções `CnpjInvalidoException`, `SolicitacaoInvalidaException` (com os campos) e `TransicaoInvalidaException`. Verificar com `CnpjTest` e `OrganizadorTest` (cenários de "Validação do CNPJ", campos obrigatórios e a tabela de transições) e `./mvnw test` com `ArchitectureTest` verde
- [x] 1.2 Criar a `V3__organizador.sql` (D3), a porta `OrganizadorRepository` e o `JdbcOrganizadorRepository` (inserção que traduz as restrições únicas, busca por id e por usuário, gravação condicional por estado, listagem com filtro, ordem, paginação e junção com `usuario`). Atualizar a lista de migrações esperada no `BaseServiceIT`. Verificar com `OrganizadorPersistenceIT` (Testcontainers) e `./mvnw verify -Dit.test='OrganizadorPersistenceIT,BaseServiceIT'`

## 2. Casos de uso e API (US-15.2)

- [x] 2.1 Implementar o `OrganizadorService` (solicitar com `syncProfile`, consultar a própria, listar, aprovar e suspender com Keycloak primeiro, gravação condicional e compensação, D4) e a porta `RoleAdmin`. Verificar com `OrganizadorServiceTest` (Mockito): ordem Keycloak → banco; `503` sem gravar; corrida perdida → compensação e `409`; erro de gravação → compensação e erro propagado; compensação que falha é registrada e não esconde o erro original; `404`; `409` de transição sem chamar o Keycloak; segunda solicitação e CNPJ repetido
- [x] 2.2 Copiar `SecurityConfig.java` do arquivo compartilhado (`cp`, sem edições) e implementar `OrganizadorController`, `AdminOrganizadorController` e `OrganizadorExceptionHandler` (D7). Verificar com `@WebMvcTest` importando o `SecurityConfig`: `201` com `Location`; `400` com `campos`, `CNPJ_INVALIDO`; `409` `CNPJ_DUPLICADO`, `SOLICITACAO_EXISTENTE`, `TRANSICAO_INVALIDA`; `404`; `503`; `400` para `estado`, `page` e `size` inválidos; `401` sem token; `403` para quem não tem `ADMIN` (inclusive `ORGANIZADOR`), sem chamar o serviço
- [ ] 2.3 Documentar as rotas, os códigos de erro e o fluxo no `services/iam/README.md`. Verificar relendo a seção e conferindo os links

## 3. Papel no Keycloak (US-15.3)

- [x] 3.1 Implementar `keycloak/KeycloakRoleAdmin` (D5) com `KEYCLOAK_CLIENT_ID` (padrão `eventflow-iam`) e `KEYCLOAK_CLIENT_SECRET` (padrão vazio) no `application.yaml` e no `services/iam/.env.example` (D6). Verificar com `KeycloakRoleAdminTest` contra um servidor HTTP local: token por `client_credentials` com o segredo; `GET` do papel; `POST` e `DELETE` do mapeamento com o papel no corpo; `5xx`, conexão recusada e segredo ausente → `IdentityProviderUnavailableException`
- [ ] 3.2 Trocar a linha `realm-management` da service account em `infra/keycloak/eventflow-realm.json` pela combinada com a US-17 e documentar a permissão em `infra/keycloak/README.md`. Atualizar o comentário "Reserved" do `docker-compose.yml`. Verificar com `python3 -m json.tool` e `docker compose config -q`
- [ ] 3.3 Criar o `OrganizadorKeycloakIT` (Keycloak 26.8.2, PostgreSQL, Redis e IAM reais; tokens pelo `eventflow-iam` com senha; Admin promovido por um auxiliar novo de teste): solicitar → `PENDENTE` sem papel; não-admin `403` em listar e aprovar; listar pendentes com responsável; aprovar → papel no Keycloak e `ORGANIZADOR` no novo token; suspender → papel removido e novo token sem `ORGANIZADOR`; reaprovar; CNPJ repetido `409` e inválido `400`. Verificar com `./mvnw verify -Dit.test=OrganizadorKeycloakIT` e, no fim, `./mvnw -B spotless:check checkstyle:check verify` completo com cobertura do `domain` ≥ 70%

## 4. Telas da produtora e do Admin (US-15.4)

- [ ] 4.1 Criar `src/api/organizadores.ts` e a `CredenciamentoPage` (`/credenciamento`, logo após `/perfil` em `routes.tsx`) e o link "Credenciamento de organizador" na `PerfilPage` (D9). Verificar com Vitest: sem sessão → "Entrar" sem chamar a API; sem solicitação → formulário e envio com o token; com solicitação → situação sem formulário; mensagens de `CNPJ_INVALIDO` e `CNPJ_DUPLICADO` mantendo os campos; link no perfil
- [ ] 4.2 Criar a `OrganizadoresPage` (`/admin/organizadores`, logo após `/operador` em `routes.tsx`). Verificar com Vitest: lista pendentes por padrão; filtro chama `estado=SUSPENSO`; "Aprovar" e "Suspender" chamam a rota e recarregam a lista; `403` → mensagem de acesso negado sem ações; erro na decisão mantém a lista com mensagem. Rodar `npm run lint && npx tsc -b && npm test && npm run build`
- [ ] 4.3 Documentar as páginas no `frontend/README.md`. Verificar relendo a seção

## 5. Documentação e integração

- [ ] 5.1 Atualizar só as linhas da US-15 em `docs/modelo-dados-conceitual.md` (situação de `ORGANIZADOR`) e `docs/arquitetura-c4.md` (rotas do controlador de organizadores), apontando conflitos. Verificar relendo as seções
- [ ] 5.2 Validar a mudança com `openspec validate us-15-gestao-organizadores --strict`

## Workflow follow-up

- Arquivar a mudança (`/opsx:archive`) na própria branch, antes do PR, num commit próprio.
- Abrir o PR para `develop` com o título `feat: US-15 gestão cadastral de organizadores` e acompanhar o `ci-ok`.
- Marcar os itens US-15.1 a US-15.4 no cartão do Trello e registrar o link do PR (feito por uma pessoa).
