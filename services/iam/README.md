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

Sem uma variável obrigatória, o serviço não sobe e informa qual está faltando (`RequiredEnvironmentVariables`). Valores de exemplo estão em [`.env.example`](.env.example).

As migrações ficam em `src/main/resources/db/migration` e são aplicadas pelo Flyway na subida. A `V1__base.sql` não cria tabelas; as novas migrações começam em `V2`.

## Executar localmente

Até o `docker-compose.yml` da US-09, suba um PostgreSQL só para este serviço:

```bash
docker run -d --name iam-db -p 5432:5432 \
  -e POSTGRES_DB=iam_db -e POSTGRES_USER=iam -e POSTGRES_PASSWORD=troque-esta-senha \
  postgres:18-alpine

set -a; source .env.example; set +a
./mvnw spring-boot:run
curl http://localhost:8081/actuator/health
```

Os logs saem em JSON (formato ECS), uma linha por entrada.

## Verificações

| Comando | O que faz |
|---|---|
| `./mvnw spotless:apply` | Formata o código (google-java-format) |
| `./mvnw spotless:check checkstyle:check` | Lint, como na pipeline |
| `./mvnw test` | Testes unitários e regras de arquitetura |
| `./mvnw verify` | Unitários, integração com Testcontainers (requer Docker) e cobertura do domínio |
| `docker build -t eventflow-iam .` | Imagem do serviço |
