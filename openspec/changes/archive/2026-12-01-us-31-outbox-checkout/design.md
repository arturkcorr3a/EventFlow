# Design: Publicação segura com Transactional Outbox no Checkout (US-31)

## Context

Motivação em `proposal.md`. O Checkout hoje é o esqueleto da US-11 (só a `V1__base.sql`, sem tabelas) com o RBAC da US-14 e o gauge `eventflow_outbox_pending` da US-44, que devolve 0 enquanto a tabela `outbox` não existe. O Inventário já implementa o padrão (US-18, spec `outbox-inventario`): `OutboxRepository` (JDBC), `OutboxRelayService`, worker `OutboxRelay` e `KafkaPublicadorMensagens`.

Esta história é feita em paralelo com a US-27 (máquina de estados do pedido), que precisa gravar `order.status-changed` na outbox na mesma transação da transição, e com a US-29 (simulador de pagamento). As regras de convivência foram combinadas antes (arquivo de decisões do E5): branch, nomes de mudança, números de migração e quem edita cada arquivo compartilhado.

## Goals / Non-Goals

**Goals:**
- Atender os quatro critérios da US-31 no Checkout, com testes automatizados para cada cenário da spec `outbox-checkout`.
- Deixar pronto o caminho de publicação para as linhas `PEDIDO` que a US-27 vai gravar, sem depender das tabelas dela.

**Non-Goals:**
- Criar pedido, histórico ou qualquer evento de domínio real (US-27, US-30).
- Consumidores Kafka, `EVENTO_PROCESSADO`, retentativa e DLT (US-32).
- Outbox da Emissão. A arquitetura C4 (seção 5.4) cita a US-31 no "Worker do Outbox (Emissão)", mas a Emissão ainda não produz eventos; o worker dela entra com a US-34, reaproveitando este desenho.
- Limpeza das linhas já publicadas (nenhum documento define retenção da `outbox`).

## Decisions

### D1 — Núcleo de escrita idêntico ao do Inventário e ao da US-27

`NovaMensagem`, `MensagemOutbox`, `OutboxRepository`, `JdbcOutboxRepository`, `ClockConfig` e `V2__outbox.sql` são gerados por um único comando (`sed` sobre os arquivos do Inventário, trocando o pacote e o nome do banco, seguido de `spotless:apply`). A US-27 roda o mesmo comando, então os seis arquivos chegam iguais byte a byte nas duas branches e o Git faz o merge sem conflito. Eles ficam congelados: nenhuma das duas histórias os edita depois; o que faltar vai em arquivo novo.

*Alternativa descartada:* a US-27 esperar o merge da US-31. Serializaria as histórias sem necessidade.

*Consequência:* os nomes de método em português (`registrar`, `reservarPendentes`, `marcarPublicada`, `publicarPendentes`) seguem o Inventário, não a regra geral de nomes em inglês do `config.yaml`. Mantivemos a convenção já usada pela outbox no projeto, já que os arquivos não podem divergir.

### D2 — Relay espelhado do Inventário

`OutboxRelayService.publicarPendentes()` roda numa transação: reserva até 50 linhas pendentes em ordem de `sequencia` (`FOR UPDATE SKIP LOCKED`), publica uma por vez esperando a confirmação do broker (`send(...).get(10 s)`), marca `publicado_em` com o `Clock` e para na primeira falha, registrando um aviso. O worker `OutboxRelay` chama o serviço a cada `outbox.relay.interval-ms` (1 s), captura qualquer erro do ciclo e pode ser desligado com `outbox.relay.enabled=false`, o que os testes de integração usam para chamar o relay à mão.

Como as marcas só são confirmadas no fim do ciclo, uma queda no meio desfaz todas e o ciclo seguinte republica o lote inteiro na mesma ordem. A entrega é *at-least-once* com `eventId` estável (o `id` da linha), e a idempotência fica a cargo do consumidor (`EVENTO_PROCESSADO`, US-32).

### D3 — Ordem por agregado com uma instância publicando por vez (advisory lock)

A ordem por agregado vem de três coisas: (a) ordem global por `sequencia`; (b) `agregado_id` como chave da mensagem, então todos os eventos de um pedido caem na mesma partição de `checkout.pedidos`; (c) parar o ciclo na primeira falha, para que uma linha posterior nunca saia antes de uma anterior.

Isso basta com uma instância, mas não com duas: com só `SKIP LOCKED`, a instância B pula as 50 linhas travadas pela A e pode publicar a linha 60 de um pedido antes que A consiga publicar a linha 10 do mesmo pedido (por exemplo, se A estiver esperando o broker). Por isso o ciclo começa tentando `pg_try_advisory_xact_lock(hashtext('checkout.outbox-relay'))`. Quem não consegue a trava sai do ciclo sem publicar nada; a trava é liberada sozinha no fim da transação, inclusive se a instância cair.

A trava fica atrás de uma porta nova, `OutboxRelayLock` (camada `application`), implementada em `persistence/JdbcOutboxRelayLock`, porque os arquivos do núcleo (D1) não podem ganhar métodos. O `FOR UPDATE SKIP LOCKED` do núcleo continua lá como defesa adicional.

*Alternativas descartadas:* travar por agregado (uma linha só sai se não houver linha anterior do mesmo agregado pendente em outra transação) exigiria mudar a consulta do núcleo congelado; e um relay em instância única por configuração (ShedLock, eleição de líder) traria dependência nova para o que uma função nativa do PostgreSQL resolve.

*Conflito apontado:* o Inventário (US-18) tem a mesma lacuna com várias instâncias. Ele não é alterado aqui (fora do escopo e do arquivo de decisões); fica como sugestão de melhoria.

### D4 — Publicador Kafka e contrato

`KafkaPublicadorMensagens` é o do Inventário com `SOURCE = "checkout"` e `TOPICS = Map.of("PEDIDO", "checkout.pedidos")`. Um `agregado_tipo` sem tópico gera erro sem enviar nada, então a linha fica pendente e o ciclo para nela (ver Riscos). O envelope segue a seção 4 de `docs/estrutura-mensageria-kafka.md`; o `payload` é copiado como está na linha, já que o esquema de cada `eventType` (seções 5.3 e 5.4) é responsabilidade de quem grava a linha (US-27, US-30).

### D5 — Produtor `acks=all` e idempotente

Configurado no `application.yaml` (`spring.kafka.producer.acks: all` e `properties.enable.idempotence: true`), como no Inventário. O cenário "Configuração do produtor" lê a configuração efetiva do `ProducerFactory` no contexto que sobe no teste de integração, para pegar também uma sobrescrita acidental.

### D6 — Prova do critério "mesma transação" sem o agregado Pedido

O Checkout ainda não tem agregado com estado (a tabela `pedido` é da US-27, em `V3__pedido.sql`). Os cenários do primeiro requisito usam uma tabela criada pelo próprio teste como "estado" e gravam a mudança e a linha da outbox numa `TransactionTemplate`, confirmando ou desfazendo. Isso prova que `OutboxRepository.registrar` participa da transação corrente, que é a garantia que a US-27 vai usar. As linhas de teste usam `agregado_tipo` `PEDIDO`, como combinado.

### D7 — Variável obrigatória e testes de integração

`KAFKA_BOOTSTRAP_SERVERS` entra em `RequiredEnvironmentVariables` (a US-27 pode acrescentar `INVENTARIO_URL` ao fim da lista; o conflito de uma linha é esperado). `BaseServiceIT` e `AuthorizationIT` passam um endereço fictício (`localhost:9094`), como o `BaseServiceIT` do Inventário: com a outbox vazia, o relay não abre conexão. O `OutboxRelayIT` usa PostgreSQL e Kafka reais (Testcontainers, `apache/kafka:4.3.2`, mesma imagem do Inventário) e cria o tópico `checkout.pedidos` com 6 partições, como `infra/kafka/create-topics.sh`, para que o cenário de ordem rode com mais de uma partição.

## Risks / Trade-offs

- [Linha com `agregado_tipo` desconhecido bloqueia a fila] → É erro de programação de quem grava a linha; o aviso no log cita o id da linha e o gauge `eventflow_outbox_pending` (US-44) sobe. Pular a linha quebraria a ordem por agregado, então preferimos parar.
- [Com o Kafka fora, o ciclo segura a transação e as travas até o `max.block.ms` do produtor (60 s por padrão)] → Mesmo comportamento do Inventário; ninguém mais disputa essas linhas (a gravação de novas linhas não é bloqueada, e a outra instância sai pelo advisory lock). Ajustar o tempo é configuração, sem mudar o desenho.
- [Duplicatas em caso de queda entre confirmar no broker e confirmar no banco] → Inerente ao *at-least-once*; o `eventId` estável permite a deduplicação no consumidor (US-32).
- [Só uma instância publica por vez] → Limita a vazão do relay a uma instância; aceitável no volume do projeto, e a ordem por pedido é requisito.

## Migration Plan

`V2__outbox.sql` cria a tabela vazia; não há dado a migrar. A US-27 usa a mesma `V2` (idêntica) e começa as suas tabelas na `V3`. Para desfazer, basta reverter o PR antes de qualquer serviço gravar linhas; com linhas gravadas, a tabela precisa ser esvaziada antes de remover o relay, para não perder eventos.

Ordem de merge combinada: US-31 → US-27. Conflitos previstos e triviais: `RequiredEnvironmentVariables` (lista de variáveis), `.env.example`, a tabela de estado do `docs/modelo-dados-conceitual.md` e a tabela de configuração do `services/checkout/README.md`.
