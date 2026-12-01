# Proposal

## Why

A US-15 ([cartão no Trello](https://trello.com/c/rzxfQnPX/35-us-15-gest%C3%A3o-cadastral-de-organizadores)) pede que o Admin cadastre, aprove e suspenda organizadores, para que só produtoras verificadas publiquem eventos. Hoje o papel `ORGANIZADOR` só pode ser dado pelo console do Keycloak, sem registro da produtora (razão social, CNPJ, contato) e sem fluxo de aprovação. O Inventário já exige esse papel nas rotas do organizador (US-18), então falta quem o conceda e o retire de forma controlada.

Critérios de aceitação da história:

1. Uma produtora solicita cadastro com razão social, CNPJ e contato; fica pendente até a aprovação.
2. A aprovação atribui o papel Organizador; a suspensão o remove e impede novas publicações.
3. O CNPJ é validado e não pode se repetir.

## What Changes

- **Solicitação de credenciamento.** Um usuário autenticado envia razão social, CNPJ e contato em `POST /api/iam/organizadores` e consulta a própria solicitação em `GET /api/iam/organizadores/me`. A solicitação nasce `PENDENTE`. Cada usuário tem no máximo uma.
- **Validação do CNPJ.** O IAM aceita o CNPJ com ou sem máscara, valida os dígitos verificadores (inclusive o formato alfanumérico da Receita Federal) e guarda só os 14 caracteres. CNPJ inválido responde `400`; CNPJ já usado por outra produtora responde `409`.
- **Gestão pelo Admin.** Rotas sob `/api/iam/admin/organizadores` (exigem `ADMIN`): listagem paginada com filtro por estado, `POST /{id}/aprovar` e `POST /{id}/suspender`. A aprovação muda o estado para `APROVADO` e atribui o papel `ORGANIZADOR` no Keycloak; a suspensão muda para `SUSPENSO` e remove o papel. Um suspenso pode ser aprovado de novo.
- **Sincronização com o Keycloak.** O IAM passa a usar a Admin API do Keycloak com a service account `eventflow-iam` (client credentials), já prevista no realm e no Compose. O Keycloak é alterado antes do banco; se a gravação falhar, a alteração do papel é desfeita.
- **Bloqueio de publicação.** Nada muda no Inventário: ele já exige `ORGANIZADOR` no JWT. Depois da suspensão, o próximo token do usuário (renovação da sessão, em até 5 minutos) sai sem o papel e as rotas do organizador respondem `403`.
- **SPA.** Página `/credenciamento` (formulário e situação da solicitação, com link a partir de "Meu perfil") e página `/admin/organizadores` (lista com filtro por estado, aprovar e suspender). Ambas tratam `403` com uma mensagem de acesso negado.

Fora do escopo: edição dos dados da produtora depois de enviados, recusa com motivo, notificação por e-mail, gestão geral de usuários e papéis (US-16), auditoria das alterações de papel (US-17, que lê os eventos de administração do próprio Keycloak) e regras de rota por papel na SPA (US-14).

## Capabilities

### New Capabilities

- `gestao-organizadores`: solicitação de credenciamento da produtora, validação e unicidade do CNPJ, aprovação e suspensão pelo Admin com sincronização do papel `ORGANIZADOR` no provedor de identidade, e as telas da SPA para a produtora e para o Admin.

### Modified Capabilities

Nenhuma. As regras de acesso por papel do IAM vêm do `SecurityConfig` compartilhado com a US-14 (`/api/iam/admin/**` exige `ADMIN`), e a exigência de `ORGANIZADOR` no Inventário já está em `eventos`.

## Impact

- **IAM (`services/iam`):** migração `V3__organizador.sql`; código novo em `domain` (`Organizador`, `EstadoOrganizador`, `Cnpj`), `application` (`OrganizadorService`, portas `OrganizadorRepository` e `RoleAdmin`), `persistence`, `keycloak` (`KeycloakRoleAdmin`) e `api`. `SecurityConfig` copiado do arquivo compartilhado entre US-14, US-15 e US-17. Passa a ler `KEYCLOAK_CLIENT_ID` e `KEYCLOAK_CLIENT_SECRET`, já definidas no Compose como reservadas.
- **Realm (`infra/keycloak/eventflow-realm.json`):** a service account de `eventflow-iam` ganha `view-realm` (ler o papel `ORGANIZADOR`) e `view-events` (US-17), na linha combinada entre as histórias. O cliente também passa a declarar `defaultClientScopes` (os mesmos de antes) e `optionalClientScopes: ["kc-admin-api"]`, porque o Keycloak 26.8 exige no token a audiência da Admin API (design D5).
- **SPA (`frontend`):** duas páginas, duas rotas e um link na página de perfil.
- **Documentos:** `services/iam/README.md`, `docs/modelo-dados-conceitual.md` (situação da US-15), `docs/arquitetura-c4.md` (rotas do controlador de organizadores), `infra/keycloak/README.md` e `frontend/README.md`, só nas linhas da US-15.
- **Outras histórias:** conflitos de merge previsíveis com a US-14 (`SecurityConfig`, já idêntico) e a US-17 (`eventflow-realm.json` na mesma linha, `docker-compose.yml`, `routes.tsx`, `BaseServiceIT` com a lista de migrações e o cliente da Admin API, a consolidar depois).
