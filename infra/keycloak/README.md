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

## Validade dos tokens e da sessão (US-13)

| Configuração do realm | Valor | Efeito |
|---|---|---|
| `accessTokenLifespan` | 300 s | O access token vale 5 minutos |
| `ssoSessionIdleTimeout` | 1800 s | A sessão expira após 30 minutos sem renovação |
| `ssoSessionMaxLifespan` | 36000 s | A sessão expira 10 horas após o login, mesmo com renovações |

São os padrões do Keycloak, declarados para não depender da versão. A SPA não recebe o refresh token: o IAM troca o código de autorização, guarda o refresh token no Redis com TTL igual ao `refresh_expires_in` devolvido pelo Keycloak e renova o access token para a SPA ([`services/iam/README.md`](../../services/iam/README.md)).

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
