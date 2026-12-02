# Tasks

## 1. Núcleo de escrita da outbox (critério 1)

- [x] 1.1 Gerar o núcleo com o comando da seção 2 do arquivo de decisões do E5 (`NovaMensagem`, `MensagemOutbox`, `OutboxRepository`, `JdbcOutboxRepository`, `ClockConfig`, `V2__outbox.sql`), sem edição manual depois; verificar com `diff` contra o Inventário (só pacote e banco mudam)
- [x] 1.2 Adicionar `spring-boot-starter-kafka` e `testcontainers-kafka` ao `pom.xml`, o bloco `spring.kafka` (`acks: all`, `enable.idempotence: true`) e `outbox.relay` ao `application.yaml`; verificar com `./mvnw -q compile`
- [x] 1.3 Tornar `KAFKA_BOOTSTRAP_SERVERS` obrigatória (`RequiredEnvironmentVariables`, `.env.example`, `BaseServiceIT`, `AuthorizationIT`) e cobrir o cenário "Variável ausente" em `RequiredEnvironmentVariablesTest`; ajustar o histórico esperado de migrações do `BaseServiceIT` para `1` e `2`

## 2. Relay e publicador (critérios 2, 3 e 4)

- [x] 2.1 Criar a porta `PublicadorMensagens` e `KafkaPublicadorMensagens` (`source` `checkout`, `PEDIDO` → `checkout.pedidos`) com `KafkaPublicadorMensagensTest` (envelope, tópico e chave, falha do broker, tipo sem tópico); verificar com `./mvnw test`
- [x] 2.2 Criar a porta `OutboxRelayLock` e `JdbcOutboxRelayLock` (`pg_try_advisory_xact_lock`), o `OutboxRelayService` (trava, ordem, parada na primeira falha) e o worker `OutboxRelay`, com `OutboxRelayServiceTest` (ordem e marcação, falha no meio, nada pendente, sem trava não publica); verificar com `./mvnw test`
- [x] 2.3 Criar `OutboxRelayIT` (PostgreSQL e Kafka via Testcontainers) cobrindo: mesma transação confirmada e desfeita, linha não confirmada não publicada, envelope em `checkout.pedidos`, worker periódico, ordem por agregado, duas instâncias, broker fora e de volta (com aviso em log), reentrega com o mesmo `eventId` e configuração do produtor; verificar com `./mvnw verify`

## 3. Documentação

- [ ] 3.1 Acrescentar a seção da outbox ao fim de `services/checkout/README.md` e marcar `KAFKA_BOOTSTRAP_SERVERS` como obrigatória na tabela de configuração
- [ ] 3.2 Atualizar as tabelas de estado de `docs/estrutura-mensageria-kafka.md` (seção 9) e `docs/modelo-dados-conceitual.md` (linha "Tabelas técnicas")

## 4. Verificação final

- [ ] 4.1 Rodar `./mvnw verify` em `services/checkout` (Spotless, Checkstyle, unitários, ITs e JaCoCo) e `openspec validate us-31-outbox-checkout --strict`, ambos sem erro

## Workflow follow-up

- Arquivar a mudança com `/opsx:archive` na própria branch, como último commit antes do PR.
- Abrir o PR para `develop` e acompanhar o job `ci-ok`.
