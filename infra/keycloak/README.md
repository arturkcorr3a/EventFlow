# Keycloak

Provedor de identidade do EventFlow. O arquivo [`eventflow-realm.json`](eventflow-realm.json) define o realm `eventflow`, que o Keycloak importa na subida (`--import-realm`).

## Cadastro e login (US-12)

O cadastro e o login acontecem nas páginas do próprio Keycloak, abertas pela SPA com o fluxo de código de autorização e PKCE (S256) do cliente público `eventflow-spa`. A senha nunca passa pela SPA nem pelos serviços.

| Configuração do realm | Efeito |
|---|---|
| `registrationAllowed` | A página de login oferece "Cadastre-se". A SPA abre o cadastro direto com `prompt=create` |
| `registrationEmailAsUsername` | O cadastro pede nome, sobrenome, e-mail e senha, e o login é feito com o e-mail |
| `default-roles-eventflow` contém `CLIENTE` | Toda conta nova recebe o papel `CLIENTE` e nenhum outro papel da plataforma |
| `internationalizationEnabled`, `defaultLocale: pt-BR` | Páginas em português |
| `bruteForceProtected` | Falhas seguidas travam a conta temporariamente |

E-mail inexistente, senha errada e conta travada exibem a mesma mensagem ("Nome de usuário ou senha inválida."), então a página não revela se o e-mail tem conta. O teste [`KeycloakRealmIT`](../../services/iam/src/test/java/br/pucrs/eventflow/iam/KeycloakRealmIT.java), do IAM, sobe o Keycloak com este arquivo e verifica esses comportamentos.

## Eventos de credenciais (US-17)

O Keycloak guarda os eventos que o IAM importa para a auditoria de credenciais ([`services/iam/README.md`](../../services/iam/README.md#auditoria-de-credenciais-us-17)).

| Configuração do realm | Valor | Efeito |
|---|---|---|
| `eventsEnabled`, `enabledEventTypes` | `LOGIN`, `LOGIN_ERROR`, `LOGOUT`, `UPDATE_CREDENTIAL`, `USER_DISABLED_BY_TEMPORARY_LOCKOUT`, `USER_DISABLED_BY_PERMANENT_LOCKOUT` | Eventos de usuário: login, falha de login, logout, troca de senha e bloqueio por força bruta. `UPDATE_PASSWORD` fica de fora porque o Keycloak emite junto o `UPDATE_CREDENTIAL` |
| `adminEventsEnabled`, `adminEventsDetailsEnabled` | `true` | Eventos administrativos com a representação enviada: atribuição e remoção de papéis, desabilitar conta, redefinir senha |
| `eventsExpiration`, `attributes.adminEventsExpiration` | 604800 s | O Keycloak apaga os eventos depois de 7 dias; o IAM precisa importá-los antes |

A service account do cliente `eventflow-iam` tem, além de `manage-users`, `view-users` e `query-users`, os papéis `view-realm` e `view-events` de `realm-management`, que permitem ler `/admin/realms/eventflow/events` e `/admin-events`. Desde o Keycloak 26.8, a Admin API só aceita tokens com a audiência dela, que o escopo `kc-admin-api` acrescenta. O escopo é opcional no `eventflow-iam`, então o IAM o pede explicitamente:

```bash
TOKEN=$(curl -s -X POST http://localhost:8180/realms/eventflow/protocol/openid-connect/token \
  -d grant_type=client_credentials -d client_id=eventflow-iam -d client_secret=iam-client-secret-dev \
  -d scope=kc-admin-api | jq -r .access_token)

curl -s -H "Authorization: Bearer $TOKEN" \
  "http://localhost:8180/admin/realms/eventflow/events?direction=asc&max=20" | jq
```

Num Keycloak que já tinha o realm importado antes desta configuração, a importação não sobrescreve nada: recrie o volume (`docker compose down -v`) ou ligue os eventos em *Realm settings → Events*.

## Validade dos tokens e da sessão (US-13)

| Configuração do realm | Valor | Efeito |
|---|---|---|
| `accessTokenLifespan` | 300 s | O access token vale 5 minutos |
| `ssoSessionIdleTimeout` | 1800 s | A sessão expira após 30 minutos sem renovação |
| `ssoSessionMaxLifespan` | 36000 s | A sessão expira 10 horas após o login, mesmo com renovações |

São os padrões do Keycloak, declarados para não depender da versão. A SPA não recebe o refresh token: o IAM troca o código de autorização, guarda o refresh token no Redis com TTL igual ao `refresh_expires_in` devolvido pelo Keycloak e renova o access token para a SPA ([`services/iam/README.md`](../../services/iam/README.md)).

## Papel de organizador pela Admin API (US-15)

O IAM atribui e remove o papel `ORGANIZADOR` quando o Admin aprova ou suspende uma produtora. Para isso, usa a service account do cliente confidencial `eventflow-iam` (client credentials, com o segredo `KEYCLOAK_IAM_CLIENT_SECRET`), que tem estes papéis do cliente `realm-management`:

| Papel | Para quê |
|---|---|
| `manage-users` | Incluir e excluir papéis do realm nas contas (`/admin/realms/eventflow/users/{id}/role-mappings/realm`) |
| `view-realm` | Ler a representação do papel (`/admin/realms/eventflow/roles/ORGANIZADOR`), que a inclusão e a exclusão exigem no corpo |
| `view-users`, `query-users` | Consultar contas |
| `view-events` | Ler os eventos do realm para a auditoria (US-17) |

Desde o Keycloak 26.8, a Admin API só aceita tokens com a audiência dela, que vem do client scope `kc-admin-api`. O cliente `eventflow-iam` tem esse escopo como opcional (`optionalClientScopes`), e o IAM pede o token com `scope=kc-admin-api`. Os escopos padrão do cliente (`defaultClientScopes`) ficam declarados explicitamente, porque declarar só os opcionais no import deixaria o cliente sem `profile`, `email`, `roles` e `basic`.

O `--import-realm` não altera um realm que já existe. Num Keycloak local criado antes desta mudança, ajuste pelo console (em Clients → `eventflow-iam`: Service account roles → Assign role → `realm-management` `view-realm`; e Client scopes → Add client scope → `kc-admin-api` como Optional), ou recrie o ambiente com `docker compose down -v`, que apaga os dados locais. Sem esses ajustes, aprovar ou suspender responde `503`.

## Contas e bloqueio pela Admin API (US-16)

A gestão de usuários do IAM usa a mesma service account, sem papel novo ([`services/iam/README.md`](../../services/iam/README.md#gestão-de-usuários-us-16)):

| Chamada | Papel de `realm-management` |
|---|---|
| `GET /admin/realms/eventflow/users?search=&first=&max=&briefRepresentation=true` e `/users/count` | `view-users`, `query-users` |
| `GET /users/{id}` e `/users/{id}/role-mappings/realm/composite` | `view-users` |
| `POST` e `DELETE` em `/users/{id}/role-mappings/realm` (`OPERADOR` e `ADMIN`) | `manage-users` e `view-realm` (ler o papel) |
| `PUT /users/{id}` com `{"enabled": false}` ou `true` | `manage-users` |
| `POST /users/{id}/logout` | `manage-users` |

Comportamentos do Keycloak 26.8 em que o IAM se apoia (verificados pelo `UsuarioKeycloakIT`):

- A busca separa o texto em palavras, e cada uma precisa casar com o login, o nome, o sobrenome ou o e-mail. Uma palavra casa por prefixo, a não ser que venha entre `*` (o IAM envia `*palavra*`). A conta técnica da service account não aparece.
- Conta desabilitada não entra (`invalid_grant`, "Account disabled") e não renova o refresh token que já tinha ("User disabled"). Depois do `logout` pela Admin API, a renovação responde "Session not active", mesmo que a conta seja reabilitada.
- Desabilitar gera um admin event `UPDATE` com `updated_enabled=false`, que a auditoria importa como `BLOQUEIO`. Reabilitar não gera registro.

## Subir só o Keycloak

Com o ambiente Docker Compose, `docker compose up -d --wait keycloak` sobe o Keycloak e o banco dele ([`infra/README.md`](../README.md#keycloak)). Para não depender de nada além do Docker, rode da raiz do repositório:

```bash
docker run -d --rm --name eventflow-keycloak -p 8180:8080 \
  -e KC_BOOTSTRAP_ADMIN_USERNAME=admin -e KC_BOOTSTRAP_ADMIN_PASSWORD=admin \
  -e KEYCLOAK_IAM_CLIENT_SECRET=iam-client-secret-dev \
  -v "$PWD/infra/keycloak/eventflow-realm.json:/opt/keycloak/data/import/eventflow-realm.json:ro" \
  quay.io/keycloak/keycloak:26.8.2 start-dev --import-realm
```

- Console de administração: http://localhost:8180 (`admin` / `admin`).
- Conta do usuário (útil para testar um cadastro): http://localhost:8180/realms/eventflow/account.
- Emissor dos tokens: `http://localhost:8180/realms/eventflow`, o mesmo do ambiente Docker Compose.

Os dados ficam dentro do contêiner e somem com `docker stop eventflow-keycloak`. Para aplicar uma mudança no arquivo do realm, pare o contêiner e suba de novo.
