# Proposal

## Why

A US-16 ([cartão no Trello](https://trello.com/c/Vn7jshDP)), do épico E2 (Identidade e Governança), pede que o Admin liste usuários, atribua o papel Operador e bloqueie contas, para controlar quem opera a plataforma. Hoje isso só é possível pelo console do Keycloak: a SPA não tem tela para isso, o IAM não tem rota, e `USUARIO.estado` (`ATIVO`/`BLOQUEADO`), que existe desde a US-12, nunca muda.

Critérios de aceitação da história:

1. Busca de usuários por nome ou e-mail com paginação.
2. O Admin atribui ou remove papéis e bloqueia ou desbloqueia contas.

Checklist do cartão: US-16.1 API de listagem e alteração de papéis via Admin API do Keycloak; US-16.2 Tela de gestão de usuários.

## What Changes

- **Busca de contas.** `GET /api/iam/admin/usuarios?busca=&page=&size=` lista as contas do Keycloak (a fonte de verdade das contas; o `iam_db` só tem quem já abriu o perfil), com nome, e-mail, papéis da plataforma e situação (`ATIVO` ou `BLOQUEADO`). A busca casa trechos do nome ou do e-mail, sem diferenciar maiúsculas, e a resposta é paginada no formato das outras listagens do IAM.
- **Papéis.** `PUT` e `DELETE /api/iam/admin/usuarios/{id}/papeis/{papel}` atribuem e removem `OPERADOR` e `ADMIN`. `ORGANIZADOR` só muda pelo credenciamento da US-15 e `CLIENTE` é o papel padrão do realm; os dois são recusados com `422 PAPEL_NAO_GERENCIAVEL`.
- **Bloqueio.** `POST /api/iam/admin/usuarios/{id}/bloquear` desabilita a conta no Keycloak, encerra as sessões dela no Keycloak e marca `USUARIO.estado = BLOQUEADO`, se houver perfil. A partir daí, o login é recusado e a renovação da sessão do IAM responde `401`. O access token já emitido vale até expirar (no máximo 5 minutos). `POST .../desbloquear` faz o inverso.
- **Proteções.** O Admin não remove o próprio `ADMIN` nem bloqueia a própria conta (`409 PROPRIA_CONTA`). Assim sempre resta ao menos um Admin.
- **Consistência.** O Keycloak é alterado antes do banco, como na US-15. Se ele falhar, a resposta é `503 PROVEDOR_INDISPONIVEL` e nada é gravado.
- **Auditoria.** Nenhum código novo de auditoria: as alterações feitas pela Admin API já viram `ALTERACAO_PAPEL` e `BLOQUEIO` pela importação da US-17. Um teste de integração confirma.
- **Cliente da Admin API.** O token de client credentials do `eventflow-iam`, hoje duplicado entre o adaptador de papéis (US-15) e o de eventos (US-17), passa para um componente comum, que também atende o adaptador novo de contas. É uma refatoração sem mudança de comportamento observável.
- **SPA.** Página `/admin/usuarios`, com busca, tabela paginada, botões para dar e tirar Operador e Admin e para bloquear e desbloquear, e o link "Usuários" no hub `/admin`.

Fora do escopo: criar ou apagar contas, editar nome e e-mail, redefinir senha, revogar na hora as sessões do organizador suspenso (US-15), gerenciar o papel `ORGANIZADOR` por esta tela e invalidar o access token já emitido antes de ele expirar.

## Capabilities

### New Capabilities

- `gestao-usuarios`: busca paginada de contas pelo Admin, atribuição e remoção dos papéis `OPERADOR` e `ADMIN`, bloqueio e desbloqueio de contas com efeito no login e na sessão, proteções do Admin sobre a própria conta, consistência com o provedor de identidade e a tela da SPA.

### Modified Capabilities

- `autorizacao-rbac`: o requisito "Hub de administração" passa a incluir o link "Usuários" (`/admin/usuarios`).

## Impact

- **IAM (`services/iam`):** código novo em `domain` (`ContaUsuario`, `GestaoConta` e exceções), `application` (`AdminUsuarioService`, porta `UserDirectory`, `UsuarioRepository.updateEstado`), `persistence` (`JdbcUsuarioRepository`), `keycloak` (componente comum do token da Admin API, `KeycloakUserDirectory`, e `KeycloakRoleAdmin` e `KeycloakEventSource` refatorados para usá-lo) e `api` (`AdminUsuarioController` e tratamento de erros). Sem migração nova e sem variável de ambiente nova.
- **Realm (`infra/keycloak/eventflow-realm.json`):** sem mudança. A service account já tem `manage-users`, `view-users`, `query-users` e `view-realm`.
- **SPA (`frontend`):** `src/api/usuarios.ts`, `src/pages/admin/UsuariosPage.tsx`, rota em `routes.tsx` e link no hub (`pages/pages.tsx`).
- **Documentos:** `services/iam/README.md`, `frontend/README.md`, `infra/keycloak/README.md` (permissões usadas), `docs/arquitetura-c4.md` (controlador e serviço de sessão) e `docs/modelo-dados-conceitual.md` (`USUARIO.estado`), só nas linhas da US-16.
