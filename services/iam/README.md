# IAM

Identidade e acesso. Integra o provedor de identidade externo (Keycloak), aplica o controle de acesso por papel (Cliente, Organizador, Operador, Admin), guarda o refresh token em armazenamento chave-valor, audita o uso de credenciais e cadastra organizadores. Os tokens JWT emitidos aqui são validados por todas as rotas dos demais serviços.

## Estrutura

Projeto Spring Boot gerado a partir de [`services/_template`](../_template/) com `scripts/new-service.sh`. Os pacotes em `src/main/java/br/pucrs/eventflow/iam/` seguem as camadas da [arquitetura C4](../../docs/arquitetura-c4.md) (seção 5):

| Pacote | Papel |
|---|---|
| `api` | Controladores HTTP/WebSocket, sob o prefixo `/api/iam` |
| `application` | Casos de uso e portas de saída |
| `domain` | Regras de negócio em Java puro (alvo da cobertura mínima de 70%) |
| `persistence` | Acesso ao banco `iam_db` e ao Redis |
| `keycloak` | Chamadas aos endpoints de token e logout do Keycloak |
| `messaging` | Consumidores e produtores Kafka |
| `workers` | Tarefas agendadas |
| `config` | Configuração do Spring |

O teste `ArchitectureTest` (ArchUnit) impede dependências fora dessas regras.

Nomes: só os termos de domínio ficam em português (por exemplo, `Reserva`, `Pedido`, `EstadoReserva`), alinhados ao [modelo de dados](../../docs/modelo-dados-conceitual.md). O resto do código (classes técnicas, métodos, variáveis, testes, comentários e mensagens de log) fica em inglês, como em `ReservaRepository` e `PedidoController`.

## Configuração

| Variável | Obrigatória | Padrão | Uso |
|---|---|---|---|
| `DB_URL` | Sim | — | URL JDBC do banco `iam_db` |
| `DB_USER` | Sim | — | Usuário do banco |
| `DB_PASSWORD` | Sim | — | Senha do banco |
| `PORT` | Não | `8081` | Porta HTTP |
| `KEYCLOAK_ISSUER_URI` | Sim | — | Emissor esperado no `iss` do JWT (`http://localhost:8180/realms/eventflow`) |
| `KEYCLOAK_JWK_SET_URI` | Sim | — | Endereço das chaves públicas (JWKS) do realm, usado para validar a assinatura do JWT |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | Sim | — | Redis das sessões (`iam:refresh:*`) |
| `KEYCLOAK_URL` | Sim | — | Endereço do Keycloak visto pelo IAM (`http://keycloak:8080` no Compose). Os endpoints de token e logout são esse endereço seguido do caminho do `KEYCLOAK_ISSUER_URI` |
| `KEYCLOAK_SPA_CLIENT_ID` | Sim | — | Cliente com que a SPA faz login (`eventflow-spa`); o IAM troca o código e renova a sessão em nome dele |
| `SESSAO_COOKIE_SECURE` | Não | `false` | Marca o cookie de sessão como `Secure`. Deve ser `true` atrás de HTTPS; fica `false` só porque o ambiente local usa HTTP |
| `KEYCLOAK_CLIENT_ID`, `KEYCLOAK_CLIENT_SECRET` | Reservada | — | Admin API do Keycloak com o cliente `eventflow-iam` (US-15, US-16); passada pelo Compose, ainda não lida pelo código |

As variáveis reservadas são definidas no `docker-compose.yml` para as histórias indicadas e ainda não são lidas pelo código. Sem uma variável obrigatória, o serviço não sobe e informa qual está faltando (`RequiredEnvironmentVariables`). Valores de exemplo estão em [`.env.example`](.env.example).

As migrações ficam em `src/main/resources/db/migration` e são aplicadas pelo Flyway na subida. A `V1__base.sql` não cria tabelas; as novas migrações começam em `V2`.

## Executar localmente

O [`docker-compose.yml`](../../docker-compose.yml) da raiz sobe o serviço com o banco e as demais dependências (passo a passo no [README da raiz](../../README.md#ambiente-local)):

```bash
docker compose up -d --wait iam
curl http://localhost:8081/actuator/health
```

Para rodar o serviço fora do contêiner (pela IDE ou com o Maven), suba as dependências pelo Compose e pare o contêiner do serviço, que usa a mesma porta. O [`.env.example`](.env.example) já aponta para o PostgreSQL do Compose:

```bash
docker compose up -d --wait iam && docker compose stop iam
set -a; source .env.example; set +a
./mvnw spring-boot:run
```

Os logs saem em JSON (formato ECS), uma linha por entrada.

## Perfil do usuário (US-12)

Toda rota, exceto o Actuator e as de sessão, exige um access token JWT emitido pelo realm `eventflow` do Keycloak, no cabeçalho `Authorization: Bearer`. O IAM confere a assinatura pelas chaves públicas do realm, o emissor e a expiração; sem token válido, a resposta é `401`.

| Rota | Resposta |
|---|---|
| `GET /api/iam/me` | Perfil de quem chama: `id`, `nome`, `email`, `estado`, `papeis` (só `CLIENTE`, `ORGANIZADOR`, `OPERADOR` e `ADMIN`, lidos do token) e `criadoEm`. No primeiro acesso, cria o registro em `usuario`; nos seguintes, atualiza nome e e-mail com os valores do token |

O cadastro e o login não passam pelo IAM: acontecem nas páginas do Keycloak, abertas pela SPA com PKCE ([`infra/keycloak/README.md`](../../infra/keycloak/README.md)).

Para testar a rota pelo terminal, crie uma conta pela SPA ou pela página do Keycloak e peça um token pelo cliente `eventflow-iam`, que aceita usuário e senha (só para testes; a SPA não usa esse fluxo). Com o Keycloak avulso de `infra/keycloak/README.md`, o segredo é `iam-client-secret-dev`:

```bash
TOKEN=$(curl -s -X POST http://localhost:8180/realms/eventflow/protocol/openid-connect/token \
  -d grant_type=password -d client_id=eventflow-iam -d client_secret=iam-client-secret-dev \
  -d scope=openid -d username=ana@example.com -d password='sua-senha' | jq -r .access_token)

curl -H "Authorization: Bearer $TOKEN" http://localhost:8081/api/iam/me
```

## Sessão (US-13)

O IAM é quem guarda a sessão da SPA. A SPA faz o login no Keycloak com PKCE, mas, em vez de trocar o código pelos tokens, envia o código ao IAM. O IAM faz a troca, guarda o refresh token do Keycloak no Redis e devolve à SPA só o access token (5 minutos) e um cookie de sessão. O refresh token nunca chega ao navegador.

| Rota | Entrada | Resposta |
|---|---|---|
| `POST /api/iam/sessao` | JSON `{code, codeVerifier, redirectUri}` do retorno do login | `200` com `{accessToken, expiresIn}` e o cookie; `400` sem algum campo; `401` com código inválido ou verifier errado |
| `POST /api/iam/sessao/renovacao` | Cookie de sessão | `200` com novo `{accessToken, expiresIn}` e **novo** valor de cookie (o anterior deixa de valer); `401` sem sessão válida, apagando o cookie; `503` com o Keycloak fora do ar, mantendo a sessão |
| `DELETE /api/iam/sessao` | Cookie de sessão | `204`, apagando o cookie. Revoga a sessão no Redis e no Keycloak; uma renovação posterior responde `401`. Idempotente |

- **Cookie:** `eventflow_sessao`, `HttpOnly`, `SameSite=Strict`, `Path=/api/iam/sessao`, `Max-Age` igual à validade da sessão e `Secure` conforme `SESSAO_COOKIE_SECURE`. O valor é aleatório (256 bits).
- **Redis:** chave `iam:refresh:<SHA-256 do valor do cookie>`, com JSON `{refreshToken, sub}` e TTL igual ao `refresh_expires_in` do Keycloak (até 30 minutos sem renovação, no máximo 10 horas após o login). O valor do cookie não é gravado.
- **Sem bearer:** as rotas de sessão autenticam pelo cookie e não leem o `Authorization`, porque a renovação acontece justamente quando o access token expirou. Quando o gateway passar a validar JWT (US-14), essas rotas precisam ficar fora dessa exigência.

Para testar pelo terminal, conclua um login pela SPA (`npm run dev`) e copie o cookie `eventflow_sessao` das ferramentas do navegador:

```bash
curl -i -X POST --cookie "eventflow_sessao=<valor>" http://localhost:8080/api/iam/sessao/renovacao
docker compose exec redis redis-cli --no-auth-warning -a "$REDIS_PASSWORD" --scan --pattern 'iam:refresh:*'
```

## Verificações

| Comando | O que faz |
|---|---|
| `./mvnw spotless:apply` | Formata o código (google-java-format) |
| `./mvnw spotless:check checkstyle:check` | Lint, como na pipeline |
| `./mvnw test` | Testes unitários e regras de arquitetura |
| `./mvnw verify` | Unitários, integração com Testcontainers (requer Docker) e cobertura do domínio. O `KeycloakRealmIT` e o `SessaoKeycloakIT` sobem o Keycloak com o realm de `infra/keycloak/` e levam cerca de 20 s cada |
| `docker build -t eventflow-iam .` | Imagem do serviço |
