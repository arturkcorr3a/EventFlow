# Checkout

Pedidos, checkout e transações. Mantém a máquina de estados do pedido (Criado, Reservado, Aguardando, Pago, Expirado), exige `Idempotency-Key` nas requisições de compra, integra o simulador de gateway de pagamento e publica os eventos de pagamento no Kafka pelo padrão Transactional Outbox.

## Pedido

O pedido nasce de uma reserva ativa do Inventário e avança pela máquina de estados da US-27 (spec [`pedido-estados`](../../openspec/specs/pedido-estados/spec.md); diagrama na seção 6.1 do [modelo de dados](../../docs/modelo-dados-conceitual.md)):

| Rota | O que faz |
|---|---|
| `POST /api/checkout/pedidos` | Corpo `{ "reservaId": "<uuid>" }`. Lê a reserva no Inventário com o token do cliente e o evento no catálogo, cria o pedido com as cópias de cliente, evento, setores e preços e o leva de `CRIADO` a `RESERVADO`. `201` com `Location` e o pedido; `400` sem `reservaId`; `401` sem token ou com token sem e-mail; `403` reserva de outro usuário; `404` reserva inexistente; `409` `RESERVA_INDISPONIVEL` (não `ATIVA` ou vencida) ou `PEDIDO_JA_EXISTE`; `503` Inventário fora do ar |
| `GET /api/checkout/pedidos/{pedidoId}` | O pedido com itens e transições aceitas, só para o dono (`404` para os demais) |

```bash
curl -X POST http://localhost:8080/api/checkout/pedidos \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"reservaId":"<id da reserva criada em POST /api/inventario/reservas>"}'
```

Estados: `CRIADO`, `RESERVADO`, `AGUARDANDO`, `PAGO` e `EXPIRADO`; os dois últimos são finais. As transições são pedidas pelo caso de uso `PedidoService.transicionar(pedidoId, motivo)`, que as US-30 (pagamento) e US-32 (eventos de reserva) vão chamar. Cada transição grava `historico_pedido` e, quando aceita, uma mensagem na outbox (agregado `PEDIDO`) na mesma transação: `order.paid` na chegada a `PAGO` e `order.status-changed` nas demais. Uma transição não permitida é gravada com `aceita = false` e registrada em log, sem mudar o pedido.

A rota de criação ainda não exige `Idempotency-Key`; o filtro é da US-28, e a restrição única em `pedido.reserva_id` já impede dois pedidos para a mesma reserva.

## Estrutura

Projeto Spring Boot gerado a partir de [`services/_template`](../_template/) com `scripts/new-service.sh`. Os pacotes em `src/main/java/br/pucrs/eventflow/checkout/` seguem as camadas da [arquitetura C4](../../docs/arquitetura-c4.md) (seção 5):

| Pacote | Papel |
|---|---|
| `api` | Controladores HTTP/WebSocket, sob o prefixo `/api/checkout` |
| `application` | Casos de uso e portas de saída |
| `domain` | Regras de negócio em Java puro (alvo da cobertura mínima de 70%) |
| `persistence` | Acesso ao banco `checkout_db` |
| `messaging` | Consumidores e produtores Kafka |
| `workers` | Tarefas agendadas |
| `config` | Configuração do Spring |

O teste `ArchitectureTest` (ArchUnit) impede dependências fora dessas regras.

Nomes: só os termos de domínio ficam em português (por exemplo, `Reserva`, `Pedido`, `EstadoReserva`), alinhados ao [modelo de dados](../../docs/modelo-dados-conceitual.md). O resto do código (classes técnicas, métodos, variáveis, testes, comentários e mensagens de log) fica em inglês, como em `ReservaRepository` e `PedidoController`.

## Configuração

| Variável | Obrigatória | Padrão | Uso |
|---|---|---|---|
| `DB_URL` | Sim | — | URL JDBC do banco `checkout_db` |
| `DB_USER` | Sim | — | Usuário do banco |
| `DB_PASSWORD` | Sim | — | Senha do banco |
| `PORT` | Não | `8083` | Porta HTTP |
| `KEYCLOAK_ISSUER_URI` | Sim | — | Emissor esperado no `iss` do JWT (`http://localhost:8180/realms/eventflow`) |
| `KEYCLOAK_JWK_SET_URI` | Sim | — | Chaves públicas (JWKS) do realm, para validar a assinatura do JWT |
| `KAFKA_BOOTSTRAP_SERVERS` | Sim | — | Kafka onde o worker do Outbox publica (`kafka:9092` no Compose, `localhost:9094` no host); também dos consumidores da US-32 |
| `INVENTARIO_URL` | Não | `http://localhost:8082` | Endereço interno do Inventário, lido na criação do pedido (US-27); o Compose passa `http://inventario:8082` |

Sem uma variável obrigatória, o serviço não sobe e informa qual está faltando (`RequiredEnvironmentVariables`). Valores de exemplo estão em [`.env.example`](.env.example).

As migrações ficam em `src/main/resources/db/migration` e são aplicadas pelo Flyway na subida. A `V1__base.sql` não cria tabelas; as novas migrações começam em `V2`.

## Autorização

Toda rota sob `/api/checkout` exige um access token do realm `eventflow`, validado pelas chaves públicas (JWKS), pelo emissor e pela expiração; sem token válido, `401`. Os papéis vêm de `realm_access.roles` (US-14), por prefixo de caminho:

| Rota | Papel exigido |
|---|---|
| `/api/checkout/admin/**` | `ADMIN` |
| `/api/checkout/organizador/**` | `ORGANIZADOR` |
| `/api/checkout/operador/**` | `OPERADOR` |
| demais rotas de `/api/checkout` | qualquer papel |

Papel insuficiente recebe `403`, e nenhum papel substitui outro. Só `/actuator/health` é público. A matriz completa está na spec [`autorizacao-rbac`](../../openspec/specs/autorizacao-rbac/spec.md).

## Executar localmente

O [`docker-compose.yml`](../../docker-compose.yml) da raiz sobe o serviço com o banco e as demais dependências (passo a passo no [README da raiz](../../README.md#ambiente-local)):

```bash
docker compose up -d --wait checkout
curl http://localhost:8083/actuator/health
```

Para rodar o serviço fora do contêiner (pela IDE ou com o Maven), suba as dependências pelo Compose e pare o contêiner do serviço, que usa a mesma porta. O [`.env.example`](.env.example) já aponta para o PostgreSQL do Compose:

```bash
docker compose up -d --wait checkout && docker compose stop checkout
set -a; source .env.example; set +a
./mvnw spring-boot:run
```

Os logs saem em JSON (formato ECS), uma linha por entrada.

## Verificações

| Comando | O que faz |
|---|---|
| `./mvnw spotless:apply` | Formata o código (google-java-format) |
| `./mvnw spotless:check checkstyle:check` | Lint, como na pipeline |
| `./mvnw test` | Testes unitários e regras de arquitetura |
| `./mvnw verify` | Unitários, integração com Testcontainers (requer Docker) e cobertura do domínio |
| `docker build -t eventflow-checkout .` | Imagem do serviço |

## Outbox

Todo evento de domínio do Checkout sai pelo padrão Transactional Outbox (US-31), conforme a spec [`outbox-checkout`](../../openspec/specs/outbox-checkout/spec.md):

- **Gravação.** O caso de uso grava o evento com `OutboxRepository.registrar(...)` na mesma transação da mudança de estado. Se a transação for desfeita, a linha também some; nada é publicado no Kafka de dentro dela. A tabela `outbox` vem da `V2__outbox.sql` e segue a seção 9 do [modelo de dados](../../docs/modelo-dados-conceitual.md).
- **Publicação.** O worker `OutboxRelay` roda a cada `outbox.relay.interval-ms` (1 s) e publica as linhas pendentes em ordem de `sequencia`, uma por vez, no tópico do agregado (`PEDIDO` → `checkout.pedidos`), com o envelope de [`docs/estrutura-mensageria-kafka.md`](../../docs/estrutura-mensageria-kafka.md) (`source` `checkout`) e o id do agregado como chave. `publicado_em` só é preenchido depois da confirmação do broker.
- **Ordem por agregado.** O ciclo para na primeira falha, e um *advisory lock* do PostgreSQL deixa só uma instância do Checkout publicar por vez; assim nenhum evento de um pedido sai antes de um anterior do mesmo pedido.
- **Kafka fora do ar.** As linhas ficam pendentes, o worker registra um aviso no log e tenta de novo no ciclo seguinte; quando o broker volta, elas saem na ordem. A entrega é *at-least-once* com o `eventId` igual ao `id` da linha, para o consumidor deduplicar em `EVENTO_PROCESSADO`.
- **Produtor.** `acks=all` e `enable.idempotence=true` (`spring.kafka.producer` no `application.yaml`).
- **Observação.** O gauge `eventflow_outbox_pending` em `/actuator/prometheus` mostra quantas linhas esperam publicação (US-44).

Os testes de integração desligam o worker com `--outbox.relay.enabled=false` e chamam o relay diretamente (`OutboxRelayIT`, com PostgreSQL e Kafka via Testcontainers).

## Consumidores

O Checkout consome `inventario.reservas` no grupo `checkout` para manter o pedido coerente com a reserva (US-32, spec [`consistencia-pedido`](../../openspec/specs/consistencia-pedido/spec.md)):

| Tipo | Efeito no pedido da reserva |
|---|---|
| `reservation.expired` | Motivo `RESERVA_EXPIRADA`: `RESERVADO` ou `AGUARDANDO` → `EXPIRADO` |
| `reservation.cancelled` | Motivo `RESERVA_CANCELADA`: `RESERVADO` ou `AGUARDANDO` → `EXPIRADO` (não há estado `CANCELADO`) |
| `reservation.created` e demais | Ignorados, sem gravar nada |

- **Transição.** O consumidor chama `PedidoService.transicionar`, então histórico e outbox seguem a máquina de estados. Uma reserva sem pedido (o cliente não chegou ao checkout) conclui a mensagem sem efeito. Se o pedido já estiver `PAGO`, a transição é rejeitada e gravada com `aceita = false` (`PAGO`→`EXPIRADO`): é o rastro da corrida entre pagamento e expiração, cuja compensação é da US-30.
- **Idempotência.** O `eventId` vai para `evento_processado` (`V5__evento_processado.sql`, consumidor `checkout`) na mesma transação do efeito; a mensagem repetida é descartada.
- **Falhas.** Confirmação do offset por mensagem, depois do commit. Falha transitória: 3 retentativas com espera de 1 s, 2 s e 4 s (`consumer.retry.*` no `application.yaml`) e, depois, `inventario.reservas.DLT` na mesma partição. JSON inválido, `schemaVersion` diferente de 1 ou mensagem sem `payload.reservaId` vão direto para a DLT.
- **Testes.** Os listeners ficam desligados por padrão nos testes (`src/test/resources/application.properties`), porque os ITs antigos apontam para `localhost:9094`, a porta do Kafka do Compose. O `ConsistenciaPedidoIT` os liga com `--spring.kafka.listener.auto-startup=true`, com PostgreSQL e Kafka via Testcontainers.
