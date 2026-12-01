# outbox-inventario Specification

## Purpose

Define como o Inventário grava eventos de domínio na `outbox`, dentro da mesma transação da mudança de estado, e os publica no Kafka sem perda, resolvendo o *Dual-Write Dilemma*.

## Requirements

### Requirement: Evento gravado na mesma transação
O Inventário DEVE (MUST) gravar a linha da `outbox` do evento de domínio na mesma transação ACID que muda o estado do agregado. Se a transação for desfeita, nem a mudança nem a linha DEVEM (MUST) existir, e o Inventário nunca DEVE (MUST) publicar no Kafka de dentro dessa transação. Cada linha tem `id` UUID, `sequencia` crescente e única, `agregado_tipo`, `agregado_id`, `tipo_evento`, `payload` em JSON, `criado_em` e `publicado_em` vazio enquanto pendente, conforme `docs/modelo-dados-conceitual.md`.

#### Scenario: Publicação grava evento e linha juntos
- **QUANDO** um evento passa de `RASCUNHO` a `PUBLICADO`
- **ENTÃO** a mesma transação grava uma linha com `tipo_evento` `event.published`, `agregado_id` igual ao id do evento e `publicado_em` vazio

#### Scenario: Falha desfaz as duas gravações
- **QUANDO** a gravação da linha da `outbox` falha durante a publicação do evento
- **ENTÃO** o evento continua `RASCUNHO` e nenhuma linha é gravada

#### Scenario: Nenhuma linha em transição que não publica
- **QUANDO** um evento é cancelado ou encerrado
- **ENTÃO** nenhuma linha é gravada na `outbox`

### Requirement: Conteúdo do event.published
A linha de `event.published` DEVE (MUST) ter como `payload` o esquema da seção 5.1 de `docs/estrutura-mensageria-kafka.md`: `eventoId`, `organizadorUsuarioId`, `nome`, `dataHora`, `local` e `setores[]` (cada um com `setorId`, `nome`, `tipo` e `capacidade`, lidos da porta `ComposicaoEvento` no momento da publicação), com datas em ISO 8601 UTC.

#### Scenario: Payload completo
- **QUANDO** um evento com dois setores é publicado
- **ENTÃO** o `payload` da linha traz os campos do evento e uma lista `setores[]` com os dois setores

### Requirement: Publicação no Kafka
O Inventário DEVE (MUST) rodar um worker que lê as linhas com `publicado_em` vazio em ordem de `sequencia` e publica cada uma no tópico do seu agregado (`EVENTO` → `inventario.eventos`, `RESERVA` → `inventario.reservas`), com o envelope da seção 4 do documento de mensageria (`eventId` igual ao `id` da linha, `eventType`, `timestamp` igual a `criado_em`, `aggregateId` e `payload`) e `aggregateId` como chave da mensagem, usando `acks=all` e produtor idempotente. O worker DEVE (MUST) preencher `publicado_em` somente depois da confirmação do broker.

#### Scenario: Mensagem publicada
- **QUANDO** existe uma linha pendente de `event.published`
- **ENTÃO** uma mensagem com o envelope esperado chega ao tópico `inventario.eventos`, com o `eventoId` como chave
- **E** a linha passa a ter `publicado_em` preenchido

#### Scenario: Mensagem de reserva publicada
- **QUANDO** existe uma linha pendente de `reservation.created`
- **ENTÃO** uma mensagem com o envelope esperado chega ao tópico `inventario.reservas`, com o id da reserva como chave
- **E** a linha passa a ter `publicado_em` preenchido

#### Scenario: Ordem preservada
- **QUANDO** há três linhas pendentes
- **ENTÃO** elas são publicadas na ordem de `sequencia`

### Requirement: Kafka fora do ar não perde evento
Quando o Kafka estiver indisponível, o Inventário DEVE (MUST) continuar aceitando a publicação de eventos, manter as linhas pendentes e publicá-las quando o broker voltar, sem duplicar mais do que a semântica *at-least-once* permite e sem derrubar o serviço.

#### Scenario: Broker indisponível
- **QUANDO** o Kafka está parado e um evento é publicado
- **ENTÃO** a API responde `200`, a linha fica pendente e o worker registra a falha em log sem encerrar

#### Scenario: Broker volta
- **QUANDO** o Kafka volta a responder
- **ENTÃO** o worker publica as linhas pendentes e preenche `publicado_em`

### Requirement: Worker seguro com várias instâncias
O worker DEVE (MUST) reservar as linhas que vai publicar com `FOR UPDATE SKIP LOCKED`, de modo que duas instâncias do Inventário nunca publiquem a mesma linha ao mesmo tempo.

#### Scenario: Duas instâncias
- **QUANDO** duas instâncias do worker rodam sobre as mesmas dez linhas pendentes
- **ENTÃO** cada linha é publicada por uma só delas

### Requirement: Configuração do Kafka e do diretório de imagens
O Inventário DEVE (MUST) tratar `KAFKA_BOOTSTRAP_SERVERS`, `KEYCLOAK_ISSUER_URI`, `KEYCLOAK_JWK_SET_URI` e `IMAGENS_DIR` como variáveis obrigatórias, recusando a subida e citando as que faltam, como já faz com as variáveis do banco.

#### Scenario: Variável ausente
- **QUANDO** o serviço sobe sem `KAFKA_BOOTSTRAP_SERVERS`
- **ENTÃO** a subida falha com uma mensagem que cita `KAFKA_BOOTSTRAP_SERVERS`
