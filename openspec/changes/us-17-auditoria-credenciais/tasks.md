# Tasks

As decisões citadas (D1 a D10) estão em `design.md`. Comandos Maven rodam em `services/iam/`, e os do npm em `frontend/`.

## 1. Realm e banco

- [x] 1.1 Configurar no `infra/keycloak/eventflow-realm.json` os eventos (D2): `eventsEnabled`, `enabledEventTypes`, `eventsExpiration`, `adminEventsEnabled`, `adminEventsDetailsEnabled`, `attributes.adminEventsExpiration`; `optionalClientScopes` do `eventflow-iam` com `kc-admin-api`; e a linha `"realm-management": ["manage-users", "view-users", "query-users", "view-realm", "view-events"]`. Documentar em `infra/keycloak/README.md`. Verificar com `python3 -m json.tool` e com o `KeycloakRealmIT` verde
- [x] 1.2 Copiar `SecurityConfig.java` compartilhado do épico E2 (byte a byte) e criar `V4__auditoria_credencial.sql` (D5): tabela, índices, gatilhos de somente inclusão e `auditoria_cursor`. Ajustar o histórico esperado no `BaseServiceIT`. Verificar com `AuditoriaPersistenceIT`: `UPDATE`, `DELETE` e `TRUNCATE` recusados e registro intacto

## 2. Domínio e caso de uso

- [x] 2.1 Implementar em `domain` `TipoAuditoria`, `UserEvent`, `AdminEvent` e `AuditoriaCredencial` com a classificação de D4. Verificar com `AuditoriaCredencialTest` cobrindo cada linha da tabela de D4 e os eventos ignorados (reabilitar conta, `UPDATE` sem `enabled`, `UPDATE_CREDENTIAL` de OTP), com JaCoCo do `domain` ≥ 70%
- [x] 2.2 Criar em `application` as portas `IdentityEventSource` e `AuditoriaRepository`, `EventFeed`, `AuditoriaFiltro`, `Pagina` e o `AuditoriaService` (`importEvents`, `search`) com cursor por fonte (D3). Verificar com `AuditoriaServiceTest` (Mockito): cursor avança para o maior instante só depois de gravar; página cheia pede a seguinte; provedor indisponível não avança o cursor e o ciclo seguinte importa; eventos ignorados avançam o cursor

## 3. Adaptadores, worker e API

- [x] 3.1 Implementar `persistence/JdbcAuditoriaRepository` (inserção idempotente, `usuario_id` resolvido pelo perfil, IP validado pela função `auditoria_credencial_ip`, cursor com `GREATEST`, consulta com filtros de D6). Verificar no `AuditoriaPersistenceIT`: inserção repetida ignorada; IP inválido vira nulo; filtros por e-mail (inclusive tentativa sem conta e conta sem e-mail no evento), por id, por tipo e por período; ordem do mais recente; cursor não recua
- [x] 3.2 Implementar `keycloak/KeycloakEventSource` (client credentials com `scope=kc-admin-api`, token em cache, `dateFrom`/`direction=asc`/`first`/`max`, papéis extraídos da representação) e tornar `KEYCLOAK_CLIENT_ID` e `KEYCLOAK_CLIENT_SECRET` obrigatórias (D8), atualizando `RequiredEnvironmentVariablesTest`, os ITs que sobem o IAM, `.env.example` e o comentário do `docker-compose.yml`. Verificar com `KeycloakEventSourceTest` contra servidor HTTP local e `./mvnw verify` com os ITs existentes verdes
- [x] 3.3 Implementar `workers/AuditoriaImportWorker` e `config/SchedulingConfig` com `AUDITORIA_INTERVALO` (padrão `30s`). Verificar com um teste unitário que a falha do caso de uso é registrada sem propagar
- [x] 3.4 Implementar `api/AuditoriaController` (`GET /api/iam/admin/auditoria`) com validação de `page`, `size`, `tipo`, `de` e `ate`. Verificar com `AuditoriaControllerTest` (`@WebMvcTest` com o `SecurityConfig`): `401` sem token, `403` com `CLIENTE`, `200` com `ADMIN` e o formato da página, `400` para cada parâmetro inválido
- [x] 3.5 Criar o `AuditoriaKeycloakIT` (D10) com Keycloak, PostgreSQL, Redis e IAM reais: login, senha errada, e-mail desconhecido, logout por `DELETE /api/iam/sessao`, troca de senha pela ação obrigatória, redefinição pelo Admin, atribuição e remoção de papel, desabilitar e reabilitar, força bruta; consulta pela rota com token `ADMIN` real e filtros por e-mail, id, tipo e período; reinício do IAM sem duplicatas. Verificar com `./mvnw verify -Dit.test=AuditoriaKeycloakIT`
- [x] 3.6 Documentar no `services/iam/README.md` a auditoria (rota, filtros, variáveis, como testar) e rodar `./mvnw -B spotless:check checkstyle:check verify` completo

## 4. SPA

- [x] 4.1 Criar `api/auditoria.ts` (tipos e montagem da consulta) e `pages/admin/AuditoriaPage.tsx` (D9), com a rota `/admin/auditoria` logo após `/admin` em `routes.tsx`. Verificar com `AuditoriaPage.test.tsx`: chamada com o token e tabela com tipos em português; filtros enviam `usuario`, `tipo`, `de` e `ate` e voltam à página 0; "Próxima" pede a página seguinte com os mesmos filtros; `403` mostra "Acesso restrito a administradores."; sem sessão oferece "Entrar" e não chama a API
- [x] 4.2 Atualizar `frontend/README.md` com a página e rodar `npm run lint && npx tsc -b && npm test && npm run build`

## 5. Documentação e verificação final

- [x] 5.1 Atualizar só as linhas da US-17 em `docs/modelo-dados-conceitual.md` §4 (regra de somente inclusão por gatilho, colunas acrescentadas) e `docs/arquitetura-c4.md` §5.1 (worker de importação a partir dos eventos do Keycloak). Verificar relendo as seções e checando os links
- [x] 5.2 Validar com `openspec validate us-17-auditoria-credenciais --strict`

## Workflow follow-up

- Arquivar a mudança na própria branch, num commit próprio, antes de abrir o PR.
- Abrir o PR para `develop` com o título `feat: US-17 auditoria de credenciais`, descrevendo a dependência de ordem da `V4` com a `V3` da US-15 e os conflitos esperados com US-14 e US-15.
