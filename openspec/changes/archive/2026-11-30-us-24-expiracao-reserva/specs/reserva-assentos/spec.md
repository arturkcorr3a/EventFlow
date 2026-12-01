# Spec Delta

## ADDED Requirements

### Requirement: Expiração da reserva no prazo
O Inventário DEVE (MUST) expirar toda reserva `ATIVA` cujo `expira_em` já passou, no máximo um intervalo do worker de expiração (1 s por padrão) depois do prazo. A expiração muda a reserva para `EXPIRADA`, preenche `encerrada_em`, devolve os assentos a `LIVRE` e os lugares aos lotes, e grava `reservation.expired` na outbox, tudo numa única transação.

#### Scenario: Reserva vencida expira
- **QUANDO** uma reserva de dois assentos e um lugar de pista completa 10 minutos sem confirmação
- **ENTÃO** ela passa a `EXPIRADA` com `encerrada_em` preenchido
- **E** os dois assentos voltam a `LIVRE`
- **E** os lotes voltam à quantidade disponível que tinham antes da reserva

#### Scenario: Reserva dentro do prazo continua ativa
- **QUANDO** se passaram 9 minutos e 59 segundos desde a criação da reserva
- **ENTÃO** ela continua `ATIVA` e os assentos continuam `RESERVADO`

#### Scenario: Assentos expirados voltam à venda
- **QUANDO** uma reserva expira
- **ENTÃO** outro cliente consegue reservar os mesmos assentos

### Requirement: Evento de expiração
O Inventário DEVE (MUST) publicar `reservation.expired` em `inventario.reservas` para cada reserva expirada, com o mesmo `payload` de `reservation.created`, `estado` `EXPIRADA` e `encerradaEm` preenchido.

#### Scenario: reservation.expired publicado
- **QUANDO** uma reserva expira e o Kafka está disponível
- **ENTÃO** o tópico `inventario.reservas` recebe uma mensagem com chave igual ao id da reserva, `eventType` `reservation.expired` e `payload.estado` `EXPIRADA`

### Requirement: Estados finais da reserva
O Inventário DEVE (MUST) tratar `EXPIRADA` e `CANCELADA` como estados finais: nenhuma transição sai deles. Uma confirmação de pagamento só é aceita para uma reserva `ATIVA` antes de `expira_em`; depois do prazo ela é recusada, mesmo que o worker ainda não tenha expirado a reserva.

#### Scenario: Pagamento depois da expiração
- **QUANDO** a confirmação de pagamento chega para uma reserva `EXPIRADA`
- **ENTÃO** a confirmação é recusada e a reserva continua `EXPIRADA`

#### Scenario: Pagamento depois do prazo, antes do worker
- **QUANDO** a confirmação de pagamento chega para uma reserva ainda `ATIVA` cujo `expira_em` já passou
- **ENTÃO** a confirmação é recusada

### Requirement: Expiração resistente a reinício
O Inventário DEVE (MUST) expirar as reservas a partir do `expira_em` gravado no PostgreSQL, sem temporizador em memória, de modo que uma reserva vencida enquanto o serviço estava parado seja expirada logo depois da subida.

#### Scenario: Serviço reinicia durante o prazo
- **QUANDO** o serviço é encerrado com uma reserva `ATIVA` e só volta depois de `expira_em`
- **ENTÃO** a nova instância expira a reserva e devolve os assentos
