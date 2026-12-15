# Proposal

## Why

A US-17 ([cartão no Trello](https://trello.com/c/BlpvUIid/41-us-17-auditoria-de-credenciais)) pede que o Admin consulte o histórico de eventos de credenciais para investigar acessos suspeitos. Hoje nada fica registrado no EventFlow: o login, a falha de login e a troca de senha acontecem nas páginas do Keycloak; o logout passa pelo IAM (US-13), mas não deixa rastro; e a atribuição de papéis e o bloqueio de contas (US-15 e US-16) vão acontecer pela Admin API do Keycloak. A tabela `AUDITORIA_CREDENCIAL` está prevista no modelo de dados (§4), mas ainda não existe.

Critérios de aceitação da história:

1. São registrados login, falha de login, logout, troca de senha, alteração de papel e bloqueio, com usuário, IP, data e hora.
2. Os registros são somente inclusão (não podem ser alterados).
3. O Admin filtra por usuário, tipo e período.

## What Changes

- **Eventos do Keycloak como fonte.** O realm `eventflow` passa a guardar eventos de usuário (`LOGIN`, `LOGIN_ERROR`, `LOGOUT`, `UPDATE_CREDENTIAL`, bloqueio por força bruta) e eventos administrativos com detalhes (mapeamento de papéis, atualização de usuário, redefinição de senha), com expiração de 7 dias. A service account `eventflow-iam` ganha `view-realm` e `view-events` e passa a poder pedir o escopo `kc-admin-api`, que o Keycloak 26.8 exige para aceitar tokens na Admin API.
- **Importação pelo IAM.** Um worker do IAM lê periodicamente `/admin/realms/eventflow/events` e `/admin-events` com a service account (client credentials), converte cada evento relevante num registro de `AUDITORIA_CREDENCIAL` e guarda um cursor de leitura por fonte. O id do evento do Keycloak é único na tabela, então reler um evento não duplica o registro. Assim a auditoria cobre também as ações da US-15 e da futura US-16, sem depender do código delas.
- **Somente inclusão no banco.** A migração `V4__auditoria_credencial.sql` cria a tabela, o cursor e gatilhos que rejeitam `UPDATE`, `DELETE` e `TRUNCATE` em `auditoria_credencial`. Conflito apontado com o modelo de dados: o Flyway e o serviço usam o mesmo usuário de banco, dono da tabela, então tirar a permissão de `UPDATE`/`DELETE` não garante nada; a linha da regra no `docs/modelo-dados-conceitual.md` é atualizada.
- **Consulta para o Admin.** Nova rota `GET /api/iam/admin/auditoria`, paginada, com filtros por usuário (e-mail ou id), tipo e período. O `SecurityConfig` compartilhado das histórias do épico E2 já exige o papel `ADMIN` em `/api/iam/admin/**`.
- **SPA.** Nova página `/admin/auditoria` com os filtros e a tabela paginada. A página trata `403` com uma mensagem de acesso negado e não depende dos papéis do usuário na SPA (guarda de rotas é da US-14).
- **Variáveis.** `KEYCLOAK_CLIENT_ID` e `KEYCLOAK_CLIENT_SECRET`, que o Compose já passava ao IAM como reservadas, passam a ser lidas (opcionais na subida, como na US-15). Variável opcional `AUDITORIA_INTERVALO` (padrão `30s`).

Fora do escopo: revogar sessões ou mudar `USUARIO.estado` no bloqueio (US-16); atribuir papéis (US-15); guarda de rotas e menu por papel na SPA (US-14); exportação ou retenção configurável dos registros; IP do usuário no logout (o Keycloak registra quem chamou o endpoint de logout, que é o IAM; ver design).

## Capabilities

### New Capabilities

- `auditoria-credenciais`: registro somente inclusão dos eventos de credenciais vindos do provedor de identidade e consulta filtrada desses registros pelo Admin, na API e na SPA.

### Modified Capabilities

Nenhuma. A sessão (`autenticacao`) e o perfil (`perfil-usuario`) não mudam de comportamento; o logout da US-13 já encerra a sessão no Keycloak, o que gera o evento importado.

## Impact

- **IAM (`services/iam`):** código novo em `domain` (tipos e classificação dos eventos), `application` (porta `IdentityEventSource`, repositório de auditoria e caso de uso), `keycloak` (`KeycloakEventSource`), `persistence` (JDBC), `workers` (importação agendada) e `api` (controlador). `SecurityConfig` substituído pela cópia compartilhada do épico E2. Migração `V4` (a `V3` é da US-15). Passa a ler `KEYCLOAK_CLIENT_ID` e `KEYCLOAK_CLIENT_SECRET`, já presentes no Compose.
- **Realm (`infra/keycloak/eventflow-realm.json`):** configuração de eventos, escopo opcional `kc-admin-api` no cliente `eventflow-iam` e papéis `view-realm`/`view-events` na service account.
- **SPA (`frontend`):** página `AuditoriaPage`, chamada da API e rota `/admin/auditoria` em `routes.tsx`.
- **Compose:** sem mudança (as variáveis já eram passadas ao IAM).
- **Documentos:** `docs/modelo-dados-conceitual.md` §4 (regra de somente inclusão, colunas acrescentadas), `docs/arquitetura-c4.md` §5.1 (linhas da US-17), `services/iam/README.md`, `infra/keycloak/README.md`, `frontend/README.md`.
- **Outras histórias:** US-14 e US-15 mexem nos mesmos arquivos compartilhados (`SecurityConfig`, `eventflow-realm.json`, `routes.tsx`, ITs que sobem o IAM); conflitos esperados e ordem de merge descritos no PR.
