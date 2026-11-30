# Serviços

Um diretório por microsserviço, cada um com um projeto Java 21 com Spring Boot independente (build, testes e Dockerfile próprios), conforme [`docs/pipeline-desenvolvimento.md`](../docs/pipeline-desenvolvimento.md).

| Diretório | Módulo do enunciado | Porta | Banco |
|---|---|---|---|
| [`gateway/`](gateway/) | API Gateway: ponto único de entrada da SPA | 8080 | — |
| [`iam/`](iam/) | IAM: identidade, autenticação e autorização | 8081 | `iam_db` |
| [`inventario/`](inventario/) | Catálogo, assentos e bloqueio | 8082 | `inventario_db` |
| [`checkout/`](checkout/) | Pedidos, checkout e transações | 8083 | `checkout_db` |
| [`emissao/`](emissao/) | Emissão de ingressos, PDF e notificações | 8084 | `emissao_db` |
| [`telemetria/`](telemetria/) | Telemetria e métricas | 8085 | `telemetria_db` |

## Modelo de serviço

Os cinco serviços de domínio foram gerados a partir de [`_template/`](_template/) com o script [`scripts/new-service.sh`](../scripts/new-service.sh):

```bash
scripts/new-service.sh <name> <port>
```

O script copia o modelo, troca os marcadores `__service__`, `__Service__` e `__port__` e formata o código. Cada serviço gerado já sai com:

- camadas `api`, `application`, `domain`, `persistence`, `messaging`, `workers` e `config`, com as regras de dependência verificadas por ArchUnit;
- `/actuator/health` (o único endpoint do Actuator exposto), logs em JSON e configuração por variáveis de ambiente;
- Flyway com a migração base `V1__base.sql`;
- Spotless, Checkstyle, JaCoCo (mínimo de 70% no pacote `domain`), testes de integração com Testcontainers e Dockerfile.
- Dockerfile multi-stage com `HEALTHCHECK` sobre `/actuator/health`: o estágio de runtime instala `curl` só para essa verificação, que vale no `docker run`, no [`docker-compose.yml`](../docker-compose.yml) e no *smoke test* da pipeline.

Todos os serviços e o gateway sobem juntos com o [`docker-compose.yml`](../docker-compose.yml) da raiz (US-09), conforme o [README da raiz](../README.md#ambiente-local).

O modelo não é compilado diretamente. Uma mudança comum a todos os serviços (versão do Spring Boot, plugin, configuração) é feita no modelo e nos cinco serviços no mesmo PR, para que eles não divirjam.

Um serviço novo só entra na pipeline depois de cadastrado em três lugares: o catálogo de [`scripts/ci-components.sh`](../scripts/ci-components.sh), os filtros do job `changes` em [`ci.yml`](../.github/workflows/ci.yml) e a matriz de [`release.yml`](../.github/workflows/release.yml).

## Convenções

- Os controladores declaram o prefixo `/api/<servico>`. O gateway repassa o caminho sem reescrever, e as chamadas entre serviços usam o mesmo caminho.
- Cada serviço acessa somente o seu banco (`<servico>_db`); o compartilhamento de dados é feito por API ou eventos Kafka.
- CORS fica no gateway; os serviços não o configuram.
- Nomes no código: só os termos de domínio ficam em português, alinhados ao [modelo de dados](../docs/modelo-dados-conceitual.md) (`Reserva`, `Pedido`, `EstadoReserva`, nomes dos módulos). O resto (classes técnicas, métodos, variáveis, testes, comentários e mensagens de log) fica em inglês, como em `ReservaRepository`, `PedidoController` e `RequiredEnvironmentVariables`.
