# outbox-checkout Specification

## Purpose

Define como o Checkout grava os eventos de domínio na `outbox`, na mesma transação da mudança de estado, e os publica no Kafka em ordem por agregado e sem perda, resolvendo o *Dual-Write Dilemma* (US-31).

## Requirements

### Requirement: Evento gravado na mesma transação do estado
O Checkout DEVE (MUST) gravar a linha da `outbox` na mesma transação ACID que muda o estado do agregado, sem publicar no Kafka de dentro dela. Se a transação for desfeita, nem a mudança nem a linha DEVEM (MUST) existir. Cada linha tem `id` UUID, `sequencia` crescente e única, `agregado_tipo`, `agregado_id`, `tipo_evento`, `payload` JSON, `criado_em` e `publicado_em` vazio enquanto pendente (modelo de dados, seção 9).

#### Scenario: Confirmação grava estado e linha juntos
- **QUANDO** uma transação muda o estado de um agregado, registra um evento na `outbox` e é confirmada
- **ENTÃO** a mudança de estado e a linha existem, com `agregado_tipo`, `agregado_id`, `tipo_evento` e `payload` informados, `sequencia` preenchida e `publicado_em` vazio

#### Scenario: Transação desfeita não deixa nenhuma das duas
- **QUANDO** uma transação muda o estado de um agregado, registra um evento na `outbox` e é desfeita
- **ENTÃO** nem a mudança de estado nem a linha da `outbox` existem

#### Scenario: Linha não confirmada não é publicada
- **QUANDO** um evento foi registrado numa transação ainda aberta e o relay executa um ciclo
- **ENTÃO** o relay não publica essa linha e nenhuma mensagem dela chega ao Kafka

### Requirement: Publicação das linhas pendentes no Kafka
O Checkout DEVE (MUST) rodar um worker periódico que publica cada linha pendente no tópico do seu agregado (`PEDIDO` → `checkout.pedidos`), com o envelope da seção 4 de `docs/estrutura-mensageria-kafka.md` (`eventId` igual ao `id` da linha, `eventType`, `schemaVersion` 1, `timestamp` igual a `criado_em`, `source` `checkout`, `aggregateId` e `payload`) e o `agregado_id` como chave. O worker DEVE (MUST) preencher `publicado_em` só depois da confirmação do broker.

#### Scenario: Mensagem publicada com o envelope
- **QUANDO** existe uma linha pendente de `PEDIDO` com `tipo_evento` `order.status-changed`
- **ENTÃO** uma mensagem com o envelope esperado chega ao tópico `checkout.pedidos`, com o id do pedido como chave
- **E** a linha passa a ter `publicado_em` preenchido

#### Scenario: Worker publica sem chamada manual
- **QUANDO** o worker está ligado e uma linha pendente é gravada
- **ENTÃO** em poucos segundos a mensagem chega ao Kafka e a linha fica com `publicado_em` preenchido

#### Scenario: Tipo de agregado sem tópico
- **QUANDO** uma linha pendente tem um `agregado_tipo` sem tópico definido
- **ENTÃO** nada é enviado ao Kafka e a linha continua pendente

#### Scenario: Nada pendente
- **QUANDO** não há linha pendente
- **ENTÃO** o ciclo do worker não publica nada

### Requirement: Ordem por agregado
O relay DEVE (MUST) publicar as linhas em ordem de `sequencia`, uma por vez, e interromper o ciclo na primeira falha, de modo que uma linha nunca seja publicada antes de outra anterior do mesmo agregado. Com várias instâncias do Checkout, DEVE (MUST) haver no máximo um ciclo do relay publicando por vez.

#### Scenario: Ordem preservada por agregado
- **QUANDO** há linhas pendentes de dois pedidos, intercaladas
- **ENTÃO** as mensagens de cada pedido chegam ao Kafka na ordem de `sequencia`, na mesma partição

#### Scenario: Falha no meio do ciclo
- **QUANDO** a publicação de uma linha falha no meio de um ciclo
- **ENTÃO** as linhas anteriores ficam publicadas, e nem a que falhou nem as seguintes são publicadas ou marcadas nesse ciclo

#### Scenario: Duas instâncias
- **QUANDO** um ciclo do relay está em andamento numa instância e outra instância executa o seu ciclo
- **ENTÃO** a segunda instância não publica nenhuma linha nesse ciclo, e as linhas pendentes continuam pendentes para o próximo

### Requirement: Kafka fora do ar não perde evento
Com o Kafka indisponível, o Checkout DEVE (MUST) manter as linhas pendentes, registrar a falha em log sem derrubar o serviço nem o worker, e publicá-las na ordem quando o broker voltar. A entrega é *at-least-once*: uma linha republicada após falha DEVE (MUST) manter o mesmo `eventId`, para que o consumidor a descarte por `EVENTO_PROCESSADO`.

#### Scenario: Broker indisponível
- **QUANDO** o Kafka está inacessível e há linhas pendentes
- **ENTÃO** o ciclo não publica nenhuma linha, todas continuam com `publicado_em` vazio e a falha é registrada em log como aviso

#### Scenario: Broker volta
- **QUANDO** o Kafka volta a responder
- **ENTÃO** o próximo ciclo publica todas as linhas pendentes, na ordem de `sequencia`, e preenche `publicado_em`

#### Scenario: Reentrega mantém o eventId
- **QUANDO** uma linha é publicada de novo porque `publicado_em` não foi gravado depois da confirmação do broker
- **ENTÃO** as duas mensagens têm o mesmo `eventId`, igual ao `id` da linha

### Requirement: Produtor confiável
O produtor Kafka do Checkout DEVE (MUST) usar `acks=all` e `enable.idempotence=true`.

#### Scenario: Configuração do produtor
- **QUANDO** o serviço sobe
- **ENTÃO** o produtor Kafka está configurado com `acks=all` e `enable.idempotence=true`

### Requirement: Kafka obrigatório na configuração
O Checkout DEVE (MUST) tratar `KAFKA_BOOTSTRAP_SERVERS` como variável obrigatória, recusando a subida e citando-a quando faltar, como já faz com as variáveis do banco e do Keycloak.

#### Scenario: Variável ausente
- **QUANDO** o serviço sobe sem `KAFKA_BOOTSTRAP_SERVERS`
- **ENTÃO** a subida falha com uma mensagem que cita `KAFKA_BOOTSTRAP_SERVERS`
