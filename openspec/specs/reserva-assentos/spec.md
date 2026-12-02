# reserva-assentos Specification

## Purpose
Define a reserva temporária de lugares no Inventário: a alocação tudo ou nada de assentos numerados e de lugares de pista, o preço pelo lote vigente e a consulta da reserva pelo dono.

## Requirements

### Requirement: Reserva tudo ou nada
O Inventário DEVE (MUST) expor `POST /api/inventario/reservas`, que reserva para o usuário do access token os assentos numerados e as quantidades de pista pedidos para um evento. Ou todos os lugares são reservados, ou nenhum: se um assento não estiver `LIVRE` (ou estiver sendo reservado naquele instante por outra requisição) ou um setor não tiver lote que cubra a quantidade, a resposta é `409` com `assentosEmConflito` e `setoresSemDisponibilidade`, e nada é gravado.

#### Scenario: Reserva de vários assentos livres
- **QUANDO** um cliente autenticado pede três assentos `LIVRE` de um evento publicado com vendas abertas
- **ENTÃO** o Inventário responde `201` com a reserva no estado `ATIVA` e um item por assento
- **E** os três assentos passam a `RESERVADO`

#### Scenario: Um dos assentos já reservado
- **QUANDO** um cliente pede três assentos e um deles já está `RESERVADO`
- **ENTÃO** o Inventário responde `409` com o assento ocupado em `assentosEmConflito`
- **E** os outros dois continuam `LIVRE` e nenhuma reserva é criada

#### Scenario: Assento vendido
- **QUANDO** um cliente pede um assento `VENDIDO`
- **ENTÃO** o Inventário responde `409` com esse assento em `assentosEmConflito`

### Requirement: Prazo da reserva
O Inventário DEVE (MUST) gravar cada reserva nova com `criadaEm` igual ao instante da criação e `expiraEm` igual a `criadaEm` mais 10 minutos, e devolver os dois na resposta.

#### Scenario: Prazo de 10 minutos
- **QUANDO** uma reserva é criada
- **ENTÃO** `expiraEm` na resposta e no banco é exatamente 10 minutos depois de `criadaEm`

### Requirement: Contador atômico da pista
O Inventário DEVE (MUST) reservar lugares de setor de pista decrementando `quantidade_disponivel` do lote de forma atômica, sem que ela fique negativa, e gerar um item de reserva por lugar, sem assento.

#### Scenario: Pista com quantidade disponível
- **QUANDO** um cliente pede 2 lugares de um setor de pista cujo lote vigente tem 5 disponíveis
- **ENTÃO** a reserva tem 2 itens sem assento
- **E** o lote fica com 3 disponíveis

#### Scenario: Pista sem quantidade suficiente
- **QUANDO** um cliente pede mais lugares de pista do que os lotes à venda do setor têm disponíveis
- **ENTÃO** o Inventário responde `409` com o setor em `setoresSemDisponibilidade`
- **E** nenhum lote é alterado

#### Scenario: Disputa pelos últimos lugares de pista
- **QUANDO** 50 clientes pedem ao mesmo tempo 1 lugar de um setor de pista com 5 disponíveis
- **ENTÃO** exatamente 5 reservas são criadas e o lote termina com 0 disponíveis

### Requirement: Disputa pelo mesmo assento
O Inventário DEVE (MUST) criar no máximo uma reserva ativa por assento, mesmo sob requisições simultâneas, e responder às requisições perdedoras com `409` sem fazê-las esperar pela vencedora.

#### Scenario: 500 requisições para o mesmo assento
- **QUANDO** 500 requisições simultâneas pedem o mesmo assento `LIVRE`
- **ENTÃO** exatamente uma responde `201` e as demais respondem `409`
- **E** existe exatamente um item de reserva para esse assento

### Requirement: Preço pelo lote vigente
O Inventário DEVE (MUST) atribuir a cada lugar o lote vigente do seu setor, segundo a regra de lote vigente da US-20 (spec `lotes-venda`). Quando esse lote esgota no meio da reserva, os lugares restantes vão para o lote que o esgotamento libera, pela mesma regra. Cada item guarda o lote e o preço unitário que o atenderam.

#### Scenario: Lote esgotado dá lugar ao próximo
- **QUANDO** o primeiro lote de um setor tem 1 lugar disponível, o segundo tem 10, e um cliente pede 2 lugares
- **ENTÃO** um item recebe o preço do primeiro lote e o outro, o do segundo
- **E** o primeiro lote fica com 0 disponíveis e o segundo, com 9

#### Scenario: Lote fora do período de venda
- **QUANDO** o único lote de um setor tem `fim_venda` no passado
- **ENTÃO** o pedido de lugares desse setor responde `409` com o setor em `setoresSemDisponibilidade`

### Requirement: Pedido de reserva válido
O Inventário DEVE (MUST) recusar o pedido sem gravar nada quando ele for inválido: `400` para pedido sem lugares, quantidade menor que 1, mais de 10 lugares no total (assentos mais quantidades de pista) ou assento ou setor repetido; `404` para evento inexistente; `422` para evento não `PUBLICADO`, vendas ainda não abertas, assento de outro evento ou setor de pista de outro evento ou numerado.

#### Scenario: Evento em rascunho
- **QUANDO** um cliente pede um assento de um evento em `RASCUNHO`
- **ENTÃO** o Inventário responde `422` e o assento continua `LIVRE`

#### Scenario: Vendas ainda não abertas
- **QUANDO** um cliente pede um assento de um evento publicado cuja `abertura_vendas_em` está no futuro
- **ENTÃO** o Inventário responde `422`

#### Scenario: Assento de outro evento
- **QUANDO** o pedido traz um assento que pertence a outro evento
- **ENTÃO** o Inventário responde `422`

#### Scenario: Pedido sem lugares
- **QUANDO** o pedido não traz assentos nem quantidades de pista
- **ENTÃO** o Inventário responde `400`

#### Scenario: Pedido com lugares demais
- **QUANDO** o pedido soma mais de 10 lugares entre assentos e quantidades de pista, inclusive com uma quantidade de pista enorme
- **ENTÃO** o Inventário responde `400` sem travar lotes nem gravar nada

### Requirement: Reserva exige access token válido
O Inventário DEVE (MUST) responder `401` às rotas de reserva sem access token válido (assinatura, emissor e expiração conferidos como no IAM) ou com um token cujo `sub` não é um identificador de usuário, sem gravar nada. O cliente da reserva é o `sub` do token.

#### Scenario: Requisição sem token
- **QUANDO** um cliente chama `POST /api/inventario/reservas` sem o cabeçalho `Authorization`
- **ENTÃO** o Inventário responde `401` e nenhum assento muda de estado

### Requirement: Consulta da reserva pelo dono
O Inventário DEVE (MUST) expor `GET /api/inventario/reservas/{id}`, que devolve `200` com a reserva ao seu dono, `403` a outro usuário e `404` quando a reserva não existe.

#### Scenario: Dono consulta a reserva
- **QUANDO** o cliente que criou a reserva a consulta
- **ENTÃO** o Inventário responde `200` com estado, prazo, itens e valor total

#### Scenario: Outro usuário consulta a reserva
- **QUANDO** um usuário diferente do dono consulta a reserva
- **ENTÃO** o Inventário responde `403`

### Requirement: Evento de reserva criada
O Inventário DEVE (MUST) gravar `reservation.created` na `outbox`, com `agregado_tipo` `RESERVA` e `agregado_id` igual ao id da reserva, na mesma transação que cria a reserva, com o `payload` da seção 5.2 da estrutura de mensageria: `reservaId`, `eventoId`, `clienteId`, `estado`, `criadaEm`, `expiraEm`, `encerradaEm` e os itens com setor, lote, assento e preço. Um pedido recusado não grava nada na `outbox`.

#### Scenario: Reserva criada grava o evento
- **QUANDO** uma reserva é criada
- **ENTÃO** a `outbox` tem uma linha pendente com `tipo_evento` `reservation.created`, `agregado_tipo` `RESERVA` e `agregado_id` igual ao id da reserva

#### Scenario: Reserva recusada não grava evento
- **QUANDO** um pedido de reserva responde `409`
- **ENTÃO** nenhuma linha é acrescentada à `outbox`

#### Scenario: reservation.created publicado com o prazo
- **QUANDO** uma reserva é criada e o Kafka está disponível
- **ENTÃO** o tópico `inventario.reservas` recebe uma mensagem com chave igual ao id da reserva e `eventType` `reservation.created`
- **E** o `payload` traz `estado` `ATIVA` e `expiraEm` igual a `criadaEm` mais 10 minutos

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

#### Scenario: Reserva disputando assentos que estão expirando
- **QUANDO** um cliente pede assentos ainda `RESERVADO` enquanto o worker expira, na mesma transação, várias reservas dos mesmos setores
- **ENTÃO** a reserva responde `409` sem travar esses assentos, e nem ela nem a expiração terminam em deadlock

### Requirement: Evento de expiração
O Inventário DEVE (MUST) publicar `reservation.expired` em `inventario.reservas` para cada reserva expirada, com o mesmo `payload` de `reservation.created`, `estado` `EXPIRADA` e `encerradaEm` preenchido.

#### Scenario: reservation.expired publicado
- **QUANDO** uma reserva expira e o Kafka está disponível
- **ENTÃO** o tópico `inventario.reservas` recebe uma mensagem com chave igual ao id da reserva, `eventType` `reservation.expired` e `payload.estado` `EXPIRADA`

### Requirement: Estados finais da reserva
O Inventário DEVE (MUST) tratar `EXPIRADA` e `CANCELADA` como estados finais: nenhuma transição sai deles. Uma confirmação de pagamento só é aceita para uma reserva `ATIVA` cujo pagamento aconteceu antes de `expira_em`; um pagamento feito depois do prazo é recusado, mesmo que o worker ainda não tenha expirado a reserva, e um pagamento feito no prazo é aceito enquanto a reserva continuar `ATIVA`, mesmo que a confirmação chegue depois do prazo (US-30).

#### Scenario: Pagamento depois da expiração
- **QUANDO** a confirmação de pagamento chega para uma reserva `EXPIRADA`
- **ENTÃO** a confirmação é recusada e a reserva continua `EXPIRADA`

#### Scenario: Pagamento depois do prazo, antes do worker
- **QUANDO** a confirmação de um pagamento feito depois de `expira_em` chega para uma reserva ainda `ATIVA`
- **ENTÃO** a confirmação é recusada

#### Scenario: Pagamento no prazo confirmado depois do prazo, antes do worker
- **QUANDO** a confirmação de um pagamento feito antes de `expira_em` chega, depois de `expira_em`, para uma reserva ainda `ATIVA`
- **ENTÃO** a reserva passa a `CONFIRMADA`

### Requirement: Expiração resistente a reinício
O Inventário DEVE (MUST) expirar as reservas a partir do `expira_em` gravado no PostgreSQL, sem temporizador em memória, de modo que uma reserva vencida enquanto o serviço estava parado seja expirada logo depois da subida.

#### Scenario: Serviço reinicia durante o prazo
- **QUANDO** o serviço é encerrado com uma reserva `ATIVA` e só volta depois de `expira_em`
- **ENTÃO** a nova instância expira a reserva e devolve os assentos

### Requirement: Cancelamento pelo dono
O Inventário DEVE (MUST) expor `POST /api/inventario/reservas/{id}/cancelamento`, com o qual o dono de uma reserva `ATIVA` e ainda no prazo desiste dela. O cancelamento muda a reserva para `CANCELADA`, preenche `encerrada_em`, devolve os assentos a `LIVRE` e os lugares aos lotes, e grava `reservation.cancelled` na outbox, tudo numa única transação, e responde `200` com a reserva cancelada.

#### Scenario: Cliente desiste da reserva
- **QUANDO** o dono cancela uma reserva `ATIVA` de dois assentos e um lugar de pista
- **ENTÃO** o Inventário responde `200` com `estado` `CANCELADA` e `encerradaEm` preenchido
- **E** os dois assentos voltam a `LIVRE` e o lote volta à quantidade disponível anterior
- **E** outro cliente consegue reservar os mesmos assentos

#### Scenario: reservation.cancelled publicado
- **QUANDO** uma reserva é cancelada e o Kafka está disponível
- **ENTÃO** o tópico `inventario.reservas` recebe uma mensagem com chave igual ao id da reserva, `eventType` `reservation.cancelled` e `payload.estado` `CANCELADA`

### Requirement: Só o dono cancela, e só reservas em aberto
O Inventário DEVE (MUST) responder `403` ao cancelamento pedido por outro usuário, `404` para reserva inexistente e `409` para reserva que não está `ATIVA` (paga, expirada ou já cancelada) ou cujo `expira_em` já passou. Nesses casos nada muda.

#### Scenario: Outro usuário tenta cancelar
- **QUANDO** um usuário diferente do dono pede o cancelamento
- **ENTÃO** o Inventário responde `403` e a reserva continua `ATIVA`

#### Scenario: Reserva paga
- **QUANDO** o dono pede o cancelamento de uma reserva `CONFIRMADA`
- **ENTÃO** o Inventário responde `409` e os assentos continuam como estavam

#### Scenario: Reserva já expirada
- **QUANDO** o dono pede o cancelamento de uma reserva `EXPIRADA`
- **ENTÃO** o Inventário responde `409`

#### Scenario: Cancelamento repetido
- **QUANDO** o dono pede o cancelamento de uma reserva já `CANCELADA`
- **ENTÃO** o Inventário responde `409` e nenhum evento novo é gravado
