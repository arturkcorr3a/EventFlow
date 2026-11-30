# IAM

Identidade e acesso. Integra o provedor de identidade externo (Keycloak), aplica o controle de acesso por papel (Cliente, Organizador, Operador, Admin), guarda o refresh token em armazenamento chave-valor, audita o uso de credenciais e cadastra organizadores. Os tokens JWT emitidos aqui são validados por todas as rotas dos demais serviços.

## Estrutura

Projeto Spring Boot gerado a partir de [`services/_template`](../_template/) com `scripts/new-service.sh`. Os pacotes em `src/main/java/br/pucrs/eventflow/iam/` seguem as camadas da [arquitetura C4](../../docs/arquitetura-c4.md) (seção 5):

| Pacote | Papel |
|---|---|
| `api` | Controladores HTTP/WebSocket, sob o prefixo `/api/iam` |
| `application` | Casos de uso e portas de saída |
| `domain` | Regras de negócio em Java puro (alvo da cobertura mínima de 70%) |
| `persistence` | Acesso ao banco `iam_db` |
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
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | Reservada | — | Redis dos *refresh tokens* (US-13); passada pelo Compose, ainda não lida pelo código |
| `KEYCLOAK_URL`, `KEYCLOAK_CLIENT_ID`, `KEYCLOAK_CLIENT_SECRET` | Reservada | — | Admin API do Keycloak com o cliente `eventflow-iam` (US-15, US-16); passada pelo Compose, ainda não lida pelo código |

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

Toda rota, exceto o Actuator, exige um access token JWT emitido pelo realm `eventflow` do Keycloak, no cabeçalho `Authorization: Bearer`. O IAM confere a assinatura pelas chaves públicas do realm, o emissor e a expiração; sem token válido, a resposta é `401`.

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

## Verificações

| Comando | O que faz |
|---|---|
| `./mvnw spotless:apply` | Formata o código (google-java-format) |
| `./mvnw spotless:check checkstyle:check` | Lint, como na pipeline |
| `./mvnw test` | Testes unitários e regras de arquitetura |
| `./mvnw verify` | Unitários, integração com Testcontainers (requer Docker) e cobertura do domínio. O `KeycloakRealmIT` sobe o Keycloak com o realm de `infra/keycloak/` e leva cerca de 20 s |
| `docker build -t eventflow-iam .` | Imagem do serviço |
