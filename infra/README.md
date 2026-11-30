# Infraestrutura

Configurações dos componentes de apoio que sobem com o [`docker-compose.yml`](../docker-compose.yml) da raiz do repositório (US-09). O passo a passo para subir o ambiente está no [README da raiz](../README.md#ambiente-local).

| Diretório | Conteúdo |
|---|---|
| [`postgres/`](postgres/) | Criação dos bancos e usuários na primeira subida |
| [`kafka/`](kafka/) | Criação dos tópicos e das DLTs a cada subida |
| [`keycloak/`](keycloak/) | Realm `eventflow` importado na subida |

## PostgreSQL

Uma instância com um banco e um usuário exclusivos por serviço (`<servico>_db`, usuário `<servico>`), mais o `keycloak_db`. O script [`postgres/init-databases.sh`](postgres/init-databases.sh) cria os bancos com as senhas do `.env` e revoga o `CONNECT` de `PUBLIC`, então um serviço não abre o banco de outro.

O script só roda com o volume vazio. Depois de mudar o script ou as senhas do `.env`, recrie o volume com `docker compose down -v`, o que apaga os dados locais.

## Redis

Exige a senha `REDIS_PASSWORD` do `.env` e grava em AOF no volume `redis-data`. Para usar o `redis-cli` dentro do contêiner, a senha já está em `REDISCLI_AUTH`: `docker compose exec redis redis-cli`.

## Kafka

Um nó KRaft (broker e controlador) com dois endereços:

| Quem conecta | Endereço |
|---|---|
| Contêineres do Compose | `kafka:9092` |
| Serviço rodando no host (IDE ou `./mvnw spring-boot:run`) | `localhost:9094` |

O broker não cria tópicos sob demanda (`auto.create.topics.enable=false`). O contêiner `kafka-init` executa [`kafka/create-topics.sh`](kafka/create-topics.sh) a cada subida e termina. O script cria os tópicos da seção 7 de [`docs/estrutura-mensageria-kafka.md`](../docs/estrutura-mensageria-kafka.md) e suas DLTs, com as partições e a retenção do documento. O script e o documento mudam juntos, no mesmo PR.

A criação usa `--if-not-exists` e não altera tópicos que já existem. Depois de mudar partições ou retenção, recrie o ambiente com `docker compose down -v`.

## Keycloak

O console fica em http://localhost:8180, com o usuário e a senha de `KEYCLOAK_ADMIN_USER` e `KEYCLOAK_ADMIN_PASSWORD` do `.env`. Na subida, o Keycloak importa [`keycloak/eventflow-realm.json`](keycloak/eventflow-realm.json). Se o realm já existir, a importação é ignorada e os usuários cadastrados são preservados; para reimportar depois de mudar o arquivo, use `docker compose down -v`. Os dados ficam no banco `keycloak_db`.

Conteúdo do realm `eventflow`:

| Item | Configuração |
|---|---|
| Papéis de realm | `CLIENTE`, `ORGANIZADOR`, `OPERADOR` e `ADMIN`; todo usuário novo recebe `CLIENTE` (`default-roles-eventflow`) |
| Cliente `eventflow-spa` | Público, fluxo de código com PKCE (`S256`), origens `http://localhost:3000` (SPA no Compose) e `http://localhost:5173` (Vite) |
| Cliente `eventflow-iam` | Confidencial, segredo `KEYCLOAK_IAM_CLIENT_SECRET` do `.env`; conta de serviço com `manage-users`, `view-users` e `query-users` para a Admin API (US-15, US-16). Os *direct access grants* servem só para pedir um token de teste pelo terminal: o login da SPA não passa pelo IAM |
| Cadastro e login (US-12) | Nas páginas do Keycloak, abertas pela SPA com PKCE; autocadastro habilitado, com e-mail como nome de usuário e páginas em pt-BR. Detalhes em [`keycloak/README.md`](keycloak/README.md) |

Um ambiente criado antes da US-12 mantém o realm antigo, sem autocadastro, porque a importação é ignorada quando o realm já existe. Para recebê-lo, recrie os volumes com `docker compose down -v`.

O segredo do `eventflow-iam` não fica no arquivo: o *placeholder* `${KEYCLOAK_IAM_CLIENT_SECRET}` é resolvido com a variável de ambiente do contêiner na importação.

### Emissor dos tokens

Os tokens saem com `iss` igual a `http://localhost:8180/realms/eventflow`, tanto quando pedidos pelo navegador quanto por um contêiner em `http://keycloak:8080` (`KC_HOSTNAME` fixo com `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true`). Por isso os serviços recebem dois endereços:

| Variável | Valor no Compose | Uso |
|---|---|---|
| `KEYCLOAK_ISSUER_URI` | `http://localhost:8180/realms/eventflow` | Conferir o `iss` do JWT |
| `KEYCLOAK_JWK_SET_URI` | `http://keycloak:8080/realms/eventflow/protocol/openid-connect/certs` | Buscar as chaves públicas pela rede interna |

Para testar o cliente do IAM pelo host:

```bash
curl -s -X POST http://localhost:8180/realms/eventflow/protocol/openid-connect/token \
  -d grant_type=client_credentials -d client_id=eventflow-iam \
  -d client_secret="$(sed -n 's/^KEYCLOAK_IAM_CLIENT_SECRET=//p' .env)"
```
