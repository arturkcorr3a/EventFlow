# Proposal: Publicação segura com Transactional Outbox no Checkout (US-31)

## Why

A história **US-31 · Publicação segura com Transactional Outbox** pede que todo evento de domínio seja gravado na mesma transação ACID do estado e publicado depois, eliminando a escrita dupla entre banco e Kafka. O Inventário já tem a sua outbox (US-18), mas o Checkout ainda não tem tabela `outbox`, produtor Kafka nem worker. Os eventos `order.status-changed` e `order.paid` (US-27, US-30), dos quais dependem a confirmação dos assentos, a emissão de ingressos e a telemetria, precisam dessa infraestrutura antes de existirem.

Critérios de aceitação do cartão:

1. A mudança de estado e a linha na tabela outbox são gravadas na mesma transação.
2. Um worker (relay) publica as linhas pendentes no Kafka, em ordem por agregado, e as marca como publicadas.
3. Se o Kafka cair, os eventos ficam pendentes e são publicados quando ele voltar, sem perda.
4. O produtor usa `acks=all` e idempotência habilitada.

## What Changes

- Tabela `outbox` no `checkout_db` (migração `V2__outbox.sql`), com a estrutura da seção 9 do modelo de dados.
- Núcleo de escrita da outbox no Checkout (porta `OutboxRepository` e implementação JDBC), gerado a partir do Inventário e idêntico ao da US-27, que vai gravar as linhas `PEDIDO` por ele.
- Worker `OutboxRelay` e caso de uso `OutboxRelayService`: publicam as linhas pendentes em ordem de `sequencia`, marcam `publicado_em` só depois da confirmação do broker e param no primeiro erro do ciclo.
- Publicador Kafka com o envelope da seção 4 de `docs/estrutura-mensageria-kafka.md` (`source` `checkout`), tópico `checkout.pedidos` para o agregado `PEDIDO` e o id do agregado como chave.
- Produtor com `acks=all` e `enable.idempotence=true`.
- Trava do relay entre instâncias (advisory lock do PostgreSQL), para que só uma instância publique por vez e a ordem por agregado se mantenha mesmo com várias réplicas do Checkout.
- `KAFKA_BOOTSTRAP_SERVERS` passa a ser variável obrigatória do Checkout.
- Documentação: README do Checkout e tabelas de estado de `docs/estrutura-mensageria-kafka.md` e `docs/modelo-dados-conceitual.md`.

Fora do escopo: o agregado `Pedido` e a gravação de `order.status-changed` (US-27), `order.paid` e pagamento (US-30), consumidores e `EVENTO_PROCESSADO` (US-32), a outbox da Emissão (US-34).

## Capabilities

### New Capabilities

- `outbox-checkout`: gravação de eventos de domínio do Checkout na outbox, na transação da mudança de estado, e publicação confiável e ordenada no Kafka.

### Modified Capabilities

Nenhuma.

## Impact

- `services/checkout/pom.xml`: `spring-boot-starter-kafka` e `testcontainers-kafka`.
- `services/checkout/src/main/resources/application.yaml`: bloco `spring.kafka` e `outbox.relay`.
- `services/checkout/src/main/resources/db/migration/V2__outbox.sql`.
- `services/checkout/src/main/java/br/pucrs/eventflow/checkout/{application,persistence,messaging,workers,config}/`.
- `RequiredEnvironmentVariables`, `.env.example` e os testes de integração que sobem o serviço (`BaseServiceIT`, `AuthorizationIT`).
- `services/checkout/README.md`, `docs/estrutura-mensageria-kafka.md`, `docs/modelo-dados-conceitual.md`.
- O gauge `eventflow_outbox_pending` (US-44) passa a medir linhas reais.
