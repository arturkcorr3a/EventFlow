# Spec Delta

## Purpose

Define a emissão automática dos ingressos pela Emissão a partir do pagamento confirmado: o consumo idempotente de `order.paid`, a criação de um `INGRESSO` por lugar do pedido com o documento da spec `ingresso-pdf`, a retentativa e a DLT, e a publicação de `ticket.issued` pelo Outbox.

## ADDED Requirements

### Requirement: Ingressos emitidos a partir de order.paid
A Emissão DEVE (MUST) consumir as mensagens `order.paid` (`schemaVersion` 1) do tópico `checkout.pedidos`, no grupo de consumo `emissao`, e criar um `INGRESSO` para cada item do pedido, com estado `EMITIDO`, um código no formato da spec `ingresso-pdf`, `emitido_em` igual ao instante da emissão em segundos inteiros, as cópias de evento, data e hora, local, setor, assento, titular e preço unitário vindas da mensagem, e o `qr_token` e o `pdf_ref` produzidos pelo documento do ingresso. Os demais tipos de evento do tópico são ignorados.

#### Scenario: Pedido com assento numerado e pista
- **QUANDO** chega um `order.paid` com dois itens, um com assento "Fila C, assento 12" e outro de pista sem assento
- **ENTÃO** a Emissão cria dois `INGRESSO`, um com o assento e outro sem assento, ambos `EMITIDO` e com o `pedido_id`, o `item_pedido_id`, o evento e o titular da mensagem, cada um com o seu preço unitário
- **E** cada um tem código distinto, `qr_token` aceito pela verificação da Emissão e um PDF gravado no `pdf_ref`

#### Scenario: Outro tipo de evento no tópico
- **QUANDO** chega uma mensagem `order.status-changed` em `checkout.pedidos`
- **ENTÃO** a Emissão não cria ingresso nem grava nada, e o offset avança

### Requirement: Emissão atômica com offset confirmado depois
A Emissão DEVE (MUST) gravar os ingressos do pedido, o registro da mensagem em `EVENTO_PROCESSADO` e a linha de `ticket.issued` na `outbox` numa única transação, e só confirmar o offset da mensagem depois que essa transação for concluída. Se a transação falha, nenhum desses registros fica gravado.

#### Scenario: Falha no meio da emissão
- **QUANDO** a emissão do segundo item de um pedido falha
- **ENTÃO** não fica gravado nenhum `INGRESSO` do pedido, nem a linha em `EVENTO_PROCESSADO`, nem `ticket.issued` na `outbox`
- **E** a mensagem é processada de novo

### Requirement: Mensagem repetida não duplica ingresso
A Emissão DEVE (MUST) descartar, sem efeito, uma mensagem cujo `eventId` já está em `EVENTO_PROCESSADO` para o consumidor `emissao`. `INGRESSO` DEVE ter restrição única em (`pedido_id`, `item_pedido_id`), de modo que nem uma mensagem republicada com outro `eventId` crie um segundo ingresso para o mesmo item.

#### Scenario: Mesma mensagem entregue duas vezes
- **QUANDO** o mesmo `order.paid` é entregue duas vezes
- **ENTÃO** o pedido tem exatamente um `INGRESSO` por item
- **E** a `outbox` tem exatamente uma linha `ticket.issued` do pedido

#### Scenario: Pedido republicado com outro eventId
- **QUANDO** um `order.paid` de um pedido já emitido chega com outro `eventId`
- **ENTÃO** nenhum ingresso novo é criado para os itens já emitidos

### Requirement: Um assento, um ingresso
`INGRESSO` DEVE (MUST) ter restrição única em (`evento_id`, `assento_id`) quando há assento. Um `order.paid` com um assento que já tem ingresso de outro pedido não emite nenhum ingresso do pedido e vai para a DLT sem retentativa, com registro em log de erro.

#### Scenario: Assento com ingresso de outro pedido
- **QUANDO** chega um `order.paid` de outro pedido com um assento que já tem ingresso
- **ENTÃO** nenhum ingresso desse pedido é criado
- **E** a mensagem vai para `checkout.pedidos.DLT` sem retentativa

### Requirement: Retentativa com backoff e DLT
A Emissão DEVE (MUST) retentar uma falha transitória da emissão 3 vezes, com espera de 1 s, 2 s e 4 s, e, esgotadas as tentativas, publicar a mensagem em `checkout.pedidos.DLT`, na mesma partição de origem, com os cabeçalhos de origem e da exceção, e seguir para a próxima mensagem. JSON inválido, `schemaVersion` diferente de 1 e conteúdo de `order.paid` inválido (campo obrigatório ausente, valor negativo ou pedido sem itens) DEVEM ir para a DLT sem retentativa.

#### Scenario: Falha transitória persistente
- **QUANDO** a gravação do PDF falha em todas as tentativas de um `order.paid`
- **ENTÃO** a emissão é tentada 4 vezes no total
- **E** a mensagem é publicada em `checkout.pedidos.DLT` e nenhum ingresso do pedido fica gravado

#### Scenario: Falha transitória que passa
- **QUANDO** a gravação do PDF falha na primeira tentativa e funciona na segunda
- **ENTÃO** os ingressos do pedido são emitidos uma vez e nada vai para a DLT

#### Scenario: Mensagem inválida
- **QUANDO** chega em `checkout.pedidos` um texto que não é JSON, ou um `order.paid` sem `itens`
- **ENTÃO** a mensagem vai para `checkout.pedidos.DLT` sem retentativa
- **E** a mensagem seguinte do tópico é processada normalmente

### Requirement: Publicação de ticket.issued pelo Outbox
A Emissão DEVE (MUST) publicar, para cada pedido emitido, uma única mensagem `ticket.issued` em `emissao.ingressos`, com a chave `pedidoId`, o envelope comum (`eventId` igual ao id da linha da `outbox`, `eventType`, `schemaVersion` 1, `timestamp`, `source` `emissao`, `aggregateId`) e o `payload` da seção 5.5 da estrutura de mensageria: `pedidoId`, `eventoId`, `clienteId`, `clienteNome`, `clienteEmail`, `valorTotal`, `emitidoEm` e `ingressos[]` com `ingressoId`, `itemPedidoId`, `setorId`, `assentoId` (nulo em pista), `codigo` e `precoUnitario`. `valorTotal` e `precoUnitario` são campos opcionais acrescentados ao contrato pela US-36, sem mudar a `schemaVersion`. O relay publica com `acks=all` e produtor idempotente, e uma linha só é marcada como publicada depois da confirmação do Kafka.

#### Scenario: ticket.issued publicado
- **QUANDO** um pedido de dois itens é emitido
- **ENTÃO** o tópico `emissao.ingressos` recebe uma mensagem com chave igual ao `pedidoId`, `eventType` `ticket.issued`, `source` `emissao` e dois itens em `payload.ingressos`, com os ids e códigos dos ingressos gravados, o `valorTotal` do pedido e o `precoUnitario` de cada ingresso

#### Scenario: Kafka indisponível na publicação
- **QUANDO** o relay não consegue publicar uma linha da `outbox`
- **ENTÃO** a linha continua pendente e é publicada num ciclo seguinte

### Requirement: Kafka obrigatório
A Emissão DEVE (MUST) recusar a subida, informando o nome da variável, quando `KAFKA_BOOTSTRAP_SERVERS` está ausente.

#### Scenario: Sem endereço do Kafka
- **QUANDO** a Emissão sobe sem `KAFKA_BOOTSTRAP_SERVERS`
- **ENTÃO** a subida falha com uma mensagem que cita `KAFKA_BOOTSTRAP_SERVERS`
