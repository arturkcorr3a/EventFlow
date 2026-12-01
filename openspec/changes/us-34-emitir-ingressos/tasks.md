# Tasks

Os grupos correspondem aos itens do checklist do cartão da US-34 no Trello: grupo 2 ao US-34.1 e ao US-34.2 (consumidor e deduplicação), grupo 3 ao US-34.3 (retentativa e DLT), grupo 4 ao US-34.4 (Outbox) e grupo 5 ao US-34.5 (teste de integração). As decisões citadas (D1 a D8) estão em `design.md`. Comandos Maven rodam em `services/emissao`.

## 1. Esquema, domínio e configuração

- [ ] 1.1 Criar `V2__ingresso.sql`, `V3__evento_processado.sql` e `V4__outbox.sql` (D5). Verificar com o `BaseServiceIT` ajustado (histórico do Flyway com as versões 1 a 4)
- [x] 1.2 Implementar no `domain` `PedidoPago` e `ItemPedidoPago` (validação dos campos obrigatórios e de ao menos um item), `Ingresso` (estado `EMITIDO`, `UTILIZADO`) e `MensagemInvalidaException`. Verificar com `PedidoPagoTest`
- [x] 1.3 Acrescentar `spring-boot-starter-kafka` e `testcontainers-kafka` ao `pom.xml`, `KAFKA_BOOTSTRAP_SERVERS` ao `RequiredEnvironmentVariables` e a configuração do Kafka ao `application.yaml` (grupo `emissao`, `StringDeserializer`, `enable-auto-commit=false`, `earliest`, `AckMode.RECORD`, produtor `acks=all` e idempotente) (D2, D7). Ajustar o `TicketTestSettings` e os ITs existentes para passar o Kafka com consumidor e relay desligados. Verificar com `RequiredEnvironmentVariablesTest` (cita `KAFKA_BOOTSTRAP_SERVERS`) e `ArchitectureTest`

## 2. Emissão idempotente (US-34.1 e US-34.2)

- [ ] 2.1 Criar as portas e os repositórios JDBC de `INGRESSO` (inserir, existe para o pedido, traduzir a violação de (`evento_id`, `assento_id`) em `AssentoJaEmitidoException`) e de `EVENTO_PROCESSADO` (registrar com `ON CONFLICT DO NOTHING`) (D3, D4, D5)
- [x] 2.2 Implementar `EmissaoIngressosService.emitir` em uma transação (D1): registro em `EVENTO_PROCESSADO`, descarte de mensagem repetida e de pedido já emitido, um `INGRESSO` por item com o documento da US-35 e `ticket.issued` na `outbox`. Verificar com `EmissaoIngressosServiceTest` (Mockito): pedido com assento e pista; mensagem repetida sem efeito; pedido já emitido sem efeito; mesmo `emitido_em` para o pedido; payload do `ticket.issued` conforme a seção 5.5
- [x] 2.3 Implementar o consumidor `OrderPaidListener` em `messaging` (D2): lê o envelope, ignora outros `eventType`, recusa `schemaVersion` diferente de 1 e conteúdo inválido com `MensagemInvalidaException`, e chama o serviço. Verificar com `OrderPaidListenerTest` (envelope válido, outro tipo ignorado, JSON inválido, versão desconhecida, sem itens)

## 3. Retentativa e DLT (US-34.3)

- [x] 3.1 Configurar o `DefaultErrorHandler` com `ExponentialBackOffWithMaxRetries(3)` (inicial de `emissao.consumidor.backoff-inicial`, padrão 1 s, multiplicador 2) e o `DeadLetterPublishingRecoverer`, com `MensagemInvalidaException` e `AssentoJaEmitidoException` não retentáveis (D2, D4, D8). Verificar com `KafkaConsumerConfigTest` (3 retentativas, 1 s, 2 s e 4 s; exceções não retentáveis)

## 4. Outbox da Emissão (US-34.4)

- [x] 4.1 Copiar o Outbox do Inventário para a Emissão (D6): `OutboxRepository`, `MensagemOutbox`, `NovaMensagem`, `PublicadorMensagens`, `OutboxRelayService`, `JdbcOutboxRepository`, `KafkaPublicadorMensagens` (`source` `emissao`, `PEDIDO` → `emissao.ingressos`) e o worker `OutboxRelay`. Verificar com `OutboxRelayServiceTest` (marca só depois da confirmação; para na primeira falha) e `KafkaPublicadorMensagensTest` (envelope e tópico)

## 5. Teste de integração (US-34.5)

- [ ] 5.1 Criar o `EmissaoIngressosIT` com PostgreSQL e Kafka pelo Testcontainers, o serviço de pé e o armazenamento que falha sob controle do teste (D8): pedido com assento e pista gera dois ingressos com PDF e `qr_token` válidos e um `ticket.issued` em `emissao.ingressos`; mesma mensagem duas vezes não duplica; republicação com outro `eventId` não duplica; `order.status-changed` ignorado; JSON inválido e pedido sem itens vão para a DLT sem retentativa e a mensagem seguinte é processada; falha transitória que passa emite uma vez; falha persistente vai para a DLT depois de 4 tentativas sem gravar ingresso; assento com ingresso de outro pedido vai para a DLT. Verificar com `./mvnw verify -Dit.test=EmissaoIngressosIT`

## 6. Documentação e verificação

- [x] 6.1 Documentar em `services/emissao/README.md` o consumidor, a idempotência, a DLT, o Outbox, a variável `KAFKA_BOOTSTRAP_SERVERS` obrigatória, os PDFs órfãos e como publicar um `order.paid` de exemplo pela Kafka UI. Verificar relendo a seção
- [x] 6.2 Atualizar só as linhas da US-34 em `docs/estrutura-mensageria-kafka.md` (estado atual), `docs/modelo-dados-conceitual.md` (`setor_id` em `INGRESSO`, estado atual) e `docs/arquitetura-c4.md` (estado atual), apontando o `setor_id` (D5). Verificar relendo as seções
- [ ] 6.3 Rodar `./mvnw -B spotless:check checkstyle:check verify` completo (cobertura do `domain` ≥ 70%) e `openspec validate us-34-emitir-ingressos --strict`

## Workflow follow-up

- Atualizar a branch com a `develop` depois do merge da US-35.
- Arquivar a mudança (`/opsx:archive`) na própria branch, antes do PR, num commit próprio.
- Abrir o PR para `develop` com o título `feat: US-34 emitir ingressos a partir do pagamento confirmado` e acompanhar o `ci-ok`.
- Marcar os itens US-34.1 a US-34.5 no cartão do Trello, aplicar a etiqueta "Em revisão" e registrar o link do PR (feito por uma pessoa).
