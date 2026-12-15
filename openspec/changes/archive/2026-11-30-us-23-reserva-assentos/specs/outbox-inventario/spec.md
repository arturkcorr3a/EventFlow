# Spec Delta

## MODIFIED Requirements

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
