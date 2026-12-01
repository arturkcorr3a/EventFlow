# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/emissao-ingressos/spec.md`.

Estado atual que molda a abordagem (branch criada a partir da US-35, que ainda está em revisão; `develop` em 0d93ddb, depois do E4):

- **Emissão:** tem o domínio e os adaptadores do documento do ingresso da US-35 (`CodigoIngresso`, `DadosIngresso`, `DocumentoIngressoService.gerar`, que devolve `qr_token` e `pdf_ref` e não regera um PDF já gravado). Não tem tabelas (`V1__base.sql` vazia), não depende do Kafka e lê `KAFKA_BOOTSTRAP_SERVERS` só como variável reservada.
- **Outbox do Inventário (US-18):** tabela `outbox` com `sequencia` (identidade), relay `OutboxRelayService` + worker `OutboxRelay` (`@Scheduled`, `FOR UPDATE SKIP LOCKED`, marca a linha só depois da confirmação do Kafka), `KafkaPublicadorMensagens` com o envelope comum e o mapa de `agregado_tipo` para tópico, produtor com `acks=all` e `enable.idempotence=true` no `application.yaml`. É o padrão a repetir.
- **Contratos (`docs/estrutura-mensageria-kafka.md`):** `order.paid` em `checkout.pedidos` (chave `pedidoId`, 6 partições) com as cópias de evento, titular e itens (seção 5.4); `ticket.issued` em `emissao.ingressos` (chave `pedidoId`, 3 partições), uma mensagem por pedido (seção 5.5); grupo de consumo com o nome do serviço; offset confirmado só depois da transação; 3 retentativas com 1 s, 2 s e 4 s; DLT `<tópico>.DLT` na mesma partição, com o `DefaultErrorHandler` e o `DeadLetterPublishingRecoverer`; mensagens inválidas e violações de regra direto para a DLT. Os tópicos e as DLTs já são criados pelo `kafka-init` do Compose.
- **Modelo de dados:** `INGRESSO` (seção 7) com as cópias, `codigo` único, `qr_token`, `pdf_ref`, `estado` (`EMITIDO`, `UTILIZADO`) e `emitido_em`; restrição única em (`pedido_id`, `item_pedido_id`) (US-34) e parcial em (`evento_id`, `assento_id`) (anotada para a US-49); `EVENTO_PROCESSADO` com chave (`consumidor`, `evento_id`) e `origem` (seção 9.2).

## Goals / Non-Goals

**Goals:**

- Ingressos emitidos uma única vez por item, mesmo com reentrega, republicação ou queda no meio.
- Cada cenário da spec coberto por teste, com um teste de integração contra PostgreSQL e Kafka reais (Testcontainers) para mensagem válida, repetida, inválida, falha transitória e DLT, como pede a seção 8 da mensageria.
- Outbox da Emissão igual ao do Inventário, para que o próximo produtor (US-36, US-37) e quem mantém o código reconheçam o padrão.

**Non-Goals:**

- Publicar `order.paid` (Checkout, US-27 a US-31) e consumir `ticket.issued` (US-36, US-37).
- Rota HTTP para listar ou baixar ingressos.
- Limpeza de `EVENTO_PROCESSADO`, da `outbox` e de PDFs órfãos (D1).

## Decisions

### D1. Uma transação por mensagem, com o PDF gerado dentro dela

O consumidor chama `EmissaoIngressosService.emitir(PedidoPago, eventId)`, anotado com `@Transactional`, que na ordem:

1. insere (`emissao`, `eventId`, `checkout.pedidos`) em `EVENTO_PROCESSADO` com `ON CONFLICT DO NOTHING`; nenhuma linha inserida → mensagem já tratada, retorna sem efeito;
2. se o pedido já tem ingressos (republicação com outro `eventId`), retorna sem efeito: como a emissão é atômica, ou todos os itens do pedido foram emitidos, ou nenhum;
3. para cada item, gera o código, fixa `emitido_em` (o relógio truncado em segundos, o mesmo para o pedido inteiro), chama `DocumentoIngressoService.gerar` e insere o `INGRESSO` com o `qr_token` e o `pdf_ref`;
4. grava `ticket.issued` na `outbox`.

O id do ingresso é um UUID aleatório novo a cada tentativa. Se a transação desfaz depois de o PDF ter sido gravado, o arquivo fica órfão no volume, mas nunca é confundido com o de outro ingresso, e a tentativa seguinte gera o seu próprio PDF com o código e o carimbo que de fato ficam gravados. PDFs órfãos só aparecem em falha no meio da emissão; a limpeza fica fora do escopo e é anotada no README.

*Alternativa descartada:* gravar os ingressos numa transação e gerar os PDFs depois. Exigiria um estado intermediário sem `pdf_ref`, um worker de recuperação e um segundo ponto de publicação do `ticket.issued`. *Outra:* id e código determinísticos a partir do item, para reaproveitar o PDF de uma tentativa desfeita; o `emitido_em` também teria de ser determinístico, e o carimbo deixaria de ser o instante real da emissão.

### D2. Consumidor, offset e tratamento de erros pelo Spring Kafka

- **Consumidor:** `@KafkaListener` em `checkout.pedidos`, grupo `emissao`, valores lidos como texto (`StringDeserializer`), `enable-auto-commit=false`, `auto-offset-reset=earliest` e `AckMode.RECORD`: o container confirma o offset de cada registro depois que o método do listener retorna, e o método só retorna depois do commit da transação de D1.
- **Leitura da mensagem:** o listener lê o envelope com o `JsonMapper`, ignora `eventType` diferente de `order.paid` e converte o `payload` em `PedidoPago` (domínio), que valida os campos obrigatórios e exige ao menos um item. JSON inválido, `schemaVersion` diferente de 1 e conteúdo inválido viram `MensagemInvalidaException`.
- **Erros:** um `DefaultErrorHandler` com `ExponentialBackOffWithMaxRetries(3)` (1 s, multiplicador 2) e um `DeadLetterPublishingRecoverer`, cujo destino padrão é `<tópico>.DLT` na mesma partição e que já acrescenta os cabeçalhos de origem e da exceção. `MensagemInvalidaException` e `AssentoJaEmitidoException` são marcadas como não retentáveis. O resto (banco, disco dos PDFs, código repetido) é tratado como transitório.

*Alternativa descartada:* tópicos de retentativa (`@RetryableTopic`). Liberam a partição durante a espera, mas criam tópicos que o `create-topics.sh` não prevê e mudam a ordem das mensagens do mesmo pedido; a mensageria já fixou a retentativa no próprio consumidor.

### D3. Duas barreiras contra duplicidade

`EVENTO_PROCESSADO` descarta a reentrega da mesma mensagem (D1, passo 1). A restrição única (`pedido_id`, `item_pedido_id`) e a checagem do passo 2 cobrem a republicação com outro `eventId`. As mensagens do mesmo pedido têm a mesma chave e caem na mesma partição, então não são processadas em paralelo; a restrição única é a última barreira se isso mudar.

### D4. Assento já emitido vai para a DLT

A restrição única parcial (`evento_id`, `assento_id`) entra já nesta história, porque a tabela nasce aqui e criá-la depois exigiria outra migração sobre dados existentes. A violação dela é traduzida (pelo nome da restrição) em `AssentoJaEmitidoException`, que desfaz a emissão do pedido inteiro e vai para a DLT sem retentativa, com log de erro. Isso segue o modelo de dados ("o conflito deve gerar alerta em vez de ingresso"); o alerta no painel fica para a US-44, que já mede o volume das DLTs. A causa provável é a corrida pagamento × expiração (modelo de dados, seção 12, ponto 1), cuja compensação é da US-32.

### D5. Esquema

- `V2__ingresso.sql`: `ingresso` com as colunas do modelo de dados, mais `setor_id` e `preco_unitario`, `estado` com `CHECK` (`EMITIDO`, `UTILIZADO`), `codigo` único, as restrições de D3 e D4 e índice por `pedido_id`.
- `V3__evento_processado.sql`: chave primária (`consumidor`, `evento_id`), `origem` e `processado_em`.
- `V4__outbox.sql`: igual à do Inventário.

*Ponto apontado:* o modelo de dados não tem `setor_id` em `INGRESSO`, mas o `ticket.issued` (seção 5.5) leva `setorId` por ingresso. A coluna é acrescentada e o diagrama do modelo é atualizado no mesmo PR. O e-mail do titular não é guardado: vem da mensagem e vai direto para o `ticket.issued`.

*Ponto apontado (decidido na revisão da US-36):* o comprovante por e-mail da US-36 mostra os valores pagos. Por isso `INGRESSO` guarda também `preco_unitario`, copiado do item do `order.paid`, e o `ticket.issued` passa a levar `valorTotal` e o `precoUnitario` de cada ingresso. São campos opcionais acrescentados ao `payload`, o que pela seção 4 da mensageria não muda a `schemaVersion`. A seção 5.5 da mensageria e o diagrama do modelo são atualizados no mesmo PR.

### D6. Outbox da Emissão

Cópia do padrão do Inventário, nos pacotes equivalentes: `OutboxRepository`, `MensagemOutbox`, `NovaMensagem`, `PublicadorMensagens` e `OutboxRelayService` (`application`), `JdbcOutboxRepository` (`persistence`), `KafkaPublicadorMensagens` (`messaging`, `source` `emissao`, `agregado_tipo` `PEDIDO` → `emissao.ingressos`, chave `pedidoId`) e `OutboxRelay` (`workers`, desligável por `outbox.relay.enabled`). O produtor usa `acks=all` e `enable.idempotence=true`.

*Alternativa descartada:* extrair o Outbox para uma biblioteca comum. Os serviços são projetos Maven independentes, sem módulo compartilhado; criar um agora mudaria a estrutura de build de todos.

### D7. Configuração e testes que já existem

`KAFKA_BOOTSTRAP_SERVERS` entra no `RequiredEnvironmentVariables`. O consumidor ganha `spring.kafka.listener.auto-startup` (padrão `true`). Os ITs da US-11, US-14 e US-35, que não precisam de Kafka, passam um endereço qualquer com o consumidor e o relay desligados, pelo mesmo `TicketTestSettings` da US-35, renomeado para refletir que agora carrega as configurações comuns da Emissão.

### D8. Falha transitória nos testes

O IT sobe o serviço com uma configuração de teste que embrulha o `PdfStorage` real num armazenamento que falha as N primeiras gravações, controlado pelo teste. Assim dá para verificar "falha que passa" (N = 1) e "falha persistente" (N maior que 4), sem depender de permissões de disco. Para não esperar 7 s por mensagem, o IT reduz o backoff por propriedade (`emissao.consumidor.backoff-inicial`), mantendo 3 retentativas e o multiplicador 2; o valor de produção, 1 s, é verificado num teste de unidade da configuração.

## Risks / Trade-offs

- **PDFs órfãos em falha no meio da emissão (D1).** → Só em falha; nomes nunca reaproveitados; limpeza anotada no README como trabalho futuro.
- **Mensagem na DLT exige ação manual.** → É o comportamento definido na mensageria; o reprocessamento é republicar no tópico de origem, e a idempotência protege.
- **Retentativa bloqueia a partição por até 7 s.** → Aceitável para o volume de pedidos pagos; o pico de vendas está nas reservas, não em `order.paid`.
- **Sem o Checkout, nada chama a emissão no ambiente.** → Os testes publicam `order.paid` no formato do contrato; o README mostra como publicar uma mensagem de exemplo pela Kafka UI.
