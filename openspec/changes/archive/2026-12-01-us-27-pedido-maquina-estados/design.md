# Design

## Context

Motivação e escopo em `proposal.md`; requisitos no delta `specs/pedido-estados`.

O `checkout` só tem o esqueleto da US-11 (camadas verificadas por ArchUnit, Flyway com `V1__base.sql` vazia, JWT da US-14, gauge `eventflow_outbox_pending` da US-44, que devolve 0 enquanto a tabela `outbox` não existe). A US-31 está sendo feita em paralelo e é dona do relay e do Kafka; as duas histórias combinaram (arquivo de decisões do E5) gerar o mesmo núcleo de escrita da outbox, byte a byte, a partir do Inventário: `NovaMensagem`, `MensagemOutbox`, `OutboxRepository`, `JdbcOutboxRepository`, `ClockConfig` e `V2__outbox.sql`. Esses arquivos ficam congelados. O `pom.xml`, o `BaseServiceIT` e o `RequiredEnvironmentVariables` são da US-31.

No Inventário já existem as rotas que o Checkout precisa ler: `GET /api/inventario/reservas/{id}` (só o dono; `403` para outro usuário, `404` se não existir) e `GET /api/inventario/catalogo/eventos/{id}` (pública; dados do evento e setores com nome).

## Goals / Non-Goals

**Goals:**

- A máquina de estados inteira no domínio, em Java puro, testável sem banco e com cobertura alta.
- Toda transição, aceita ou rejeitada, passa por um único caso de uso que grava histórico e outbox na mesma transação; as US-30 e US-32 só escolhem o motivo.
- Criação do pedido com todas as cópias que o `order.paid` precisa, sem segurar conexão de banco durante as chamadas HTTP.

**Non-Goals:**

- Publicar no Kafka (US-31), exigir `Idempotency-Key` (US-28), registrar `PAGAMENTO` e falar com o gateway (US-30), consumir `reservation.*` (US-32).
- Tela de checkout na SPA.

## Decisions

### D1. A transição é pedida por um motivo, que define o destino

`MotivoTransicao` é um enum com o destino e as origens permitidas de cada motivo:

| Motivo | Origens | Destino | Condição extra |
|---|---|---|---|
| `RESERVA_CONFIRMADA` | `CRIADO` | `RESERVADO` | — |
| `PAGAMENTO_INICIADO` | `RESERVADO` | `AGUARDANDO` | — |
| `PAGAMENTO_APROVADO` | `AGUARDANDO` | `PAGO` | — |
| `PAGAMENTO_RECUSADO` | `AGUARDANDO` | `RESERVADO` | `agora < expiraEm` |
| `RESERVA_EXPIRADA` | `RESERVADO`, `AGUARDANDO` | `EXPIRADO` | — |

`Pedido.aplicar(motivo, agora)` devolve um `ResultadoTransicao` com o pedido (novo estado, ou o mesmo se rejeitada) e o `TransicaoPedido` a gravar no histórico.

Alternativa descartada: `transicionar(destino)` com uma tabela origem→destino. `AGUARDANDO`→`RESERVADO` (recusa) e `CRIADO`→`RESERVADO` (confirmação) têm o mesmo destino e regras diferentes, e o histórico e o payload pedem o motivo de qualquer forma. Pelo motivo, o chamador não consegue pedir uma combinação sem sentido (por exemplo, voltar a `RESERVADO` com motivo de expiração).

O motivo `RESERVA_EXPIRADA` não confere o relógio: quem decide que o prazo venceu é o Inventário, dono da reserva (o `reservation.expired` da US-32); `expira_em` no pedido é cópia. Já a recusa confere `agora < expiraEm`, porque o critério diz "dentro do prazo" e não há outra fonte para isso no momento do webhook. Uma recusa fora do prazo é rejeitada e o pedido fica `AGUARDANDO` até a expiração chegar.

### D2. Rejeição é resultado, não exceção

Uma transição rejeitada precisa ficar gravada (`aceita = false`). Se o caso de uso lançasse exceção dentro da transação, o `rollback` apagaria a linha do histórico. Por isso `PedidoService.transicionar(pedidoId, motivo)` devolve o `TransicaoPedido`, e quem chama olha `aceita()`. Na rejeição o serviço grava o histórico, escreve um `WARN` com pedido, origem, destino e motivo, não altera o pedido (nem a `versao`) e não grava outbox.

Nas linhas rejeitadas, `motivo` é o motivo tentado. A razão da rejeição é derivável: origem final → estado final; `PAGAMENTO_RECUSADO` rejeitado a partir de `AGUARDANDO` → fora do prazo; qualquer outro caso → transição não permitida. Assim o modelo de dados não ganha coluna nova.

### D3. Criação: a reserva nasce antes, o Checkout a confirma de forma síncrona

Segue a decisão 1 da seção 8 do C4 e o ponto 4 da seção 12 do modelo de dados: a SPA cria a reserva no Inventário e depois chama `POST /api/checkout/pedidos` com o `reservaId`. O caso de uso:

1. recusa se já existe pedido para a reserva (`409 PEDIDO_JA_EXISTE`);
2. lê a reserva no Inventário com o token do próprio cliente (repasse do `Authorization`), o que já aplica a regra de dono do Inventário;
3. exige `ATIVA` e `agora < expiraEm` (`409 RESERVA_INDISPONIVEL`);
4. lê o evento no catálogo público (nome, data, local e nomes dos setores);
5. em uma transação: cria o pedido `CRIADO`, aplica `RESERVA_CONFIRMADA` e grava pedido, itens, histórico e outbox.

As chamadas HTTP ficam fora da transação (`TransactionTemplate` só no passo 5), para não prender conexão do pool enquanto o Inventário responde. A corrida entre duas criações para a mesma reserva termina na restrição única de `pedido.reserva_id`, traduzida para `409 PEDIDO_JA_EXISTE`.

"Reserva confirmada" é, portanto, a confirmação síncrona do Inventário de que a reserva está ativa e é do cliente. `CRIADO` existe só dentro da transação de criação e aparece no histórico como origem da primeira transição.

### D4. Cópias de dados

| Campo | Fonte |
|---|---|
| `cliente_nome`, `cliente_email` | claims `name` (ou `preferred_username`) e `email` do access token, como no `PerfilController` do IAM. Token sem e-mail → `401` |
| `evento_nome`, `evento_data_hora`, `evento_local`, `setor_nome` | `GET /api/inventario/catalogo/eventos/{id}`; evento fora do catálogo → `409 RESERVA_INDISPONIVEL` |
| `expira_em`, itens (`setor_id`, `assento_id`, `preco_unitario`) | `GET /api/inventario/reservas/{id}` |
| `assento_rotulo` | **Nenhuma**: fica nulo (ver "Conflitos") |
| `valor_total` | soma dos preços dos itens |

### D5. `order.paid` já é gravado aqui

Com as cópias de D4 gravadas na criação, o payload da seção 5.4 pode ser montado pelo próprio caso de uso de transição quando o destino é `PAGO`. Gravá-lo aqui cumpre por inteiro o critério "cada transição publica o evento correspondente" e deixa para a US-30 só a escolha do motivo `PAGAMENTO_APROVADO`, sem montar payload. `pagoEm` é o `ocorrido_em` da transição. O `order.status-changed` não é gravado para `PAGO` (seção 5.3: "a transição para `PAGO` publica `order.paid` em vez deste tipo").

### D6. Concorrência: trava pessimista e `versao`

O caso de uso lê o pedido com `SELECT … FOR UPDATE`, aplica o motivo e atualiza com `WHERE id = ? AND versao = ?`, incrementando `versao`. A trava serializa transições do mesmo pedido (a segunda espera e lê o estado deixado pela primeira, sendo rejeitada se ele for final); a condição de versão é a defesa exigida pelo modelo de dados caso algum caminho futuro atualize sem a trava. Se a atualização não afetar uma linha, o serviço lança exceção e a transação inteira desfaz.

### D7. Tabelas (`V3__pedido.sql`)

Seguem a seção 6 do modelo de dados. Os enums são `text` com `CHECK`, como no Inventário. `pedido.reserva_id` é `UNIQUE` (a restrição está no modelo; a US-28 a usa para a idempotência). `item_pedido.assento_id` e `assento_rotulo` são anuláveis (pista). `historico_pedido` tem índice por `(pedido_id, ocorrido_em)`. Valores monetários em `numeric(12, 2)`, como no Inventário. Sem FK para outros bancos, só `item_pedido` e `historico_pedido` → `pedido`.

### D8. Cliente HTTP do Inventário em pacote próprio

O C4 (§5.3) tem o componente "Cliente HTTP do Inventário". Ele fica em `br.pucrs.eventflow.checkout.inventario`, implementando a porta `application.Inventario`, como o adaptador `keycloak` do IAM. O `ArchitectureTest` ganha uma regra: o pacote não depende de `api`, `persistence`, `messaging` nem `workers`. `RestClient` com `JdkClientHttpRequestFactory`, conexão em 2 s e leitura em 5 s, como os adaptadores do IAM. Erros: `404` → reserva não encontrada; `403` → reserva de outro usuário; outros `4xx`/`5xx` e falha de rede → `503 INVENTARIO_INDISPONIVEL`.

### D9. `INVENTARIO_URL` opcional, com padrão local

A URL vem de `eventflow.inventario.url: ${INVENTARIO_URL:http://localhost:8082}`, no fim do `application.yaml` (regra do arquivo de decisões). Não entra em `RequiredEnvironmentVariables`: torná-la obrigatória faria o `BaseServiceIT` e o `AuthorizationIT` deixarem de subir o serviço, e o `BaseServiceIT` é da US-31. O Compose já passa `INVENTARIO_URL=http://inventario:8082`; o padrão serve a quem roda o serviço fora do contêiner.

### D10. API e erros

`PedidoController` em `/api/checkout/pedidos`, com `ApiExceptionHandler` e `ErroResponse` (`codigo`, `mensagem`) no padrão do Inventário. A resposta é um JSON completo do pedido (id, reservaId, eventoId, evento, estado, valorTotal, expiraEm, criadoEm, itens e histórico das transições aceitas), sem depender de estado de sessão. Isso deixa a rota pronta para o filtro de `Idempotency-Key` da US-28, que vai guardar `status_http` e `corpo_resposta` e reproduzi-los. `GET` de pedido de outro usuário responde `404`, para não revelar que o pedido existe; reserva de outro usuário na criação responde `403`, repetindo o que o Inventário já informa.

### D11. Estratégia de testes por cenário

| Cenários | Teste |
|---|---|
| Estados, transições permitidas, finais, recusa fora do prazo, rejeições | `PedidoTest`, `EstadoPedidoTest` (domínio) |
| Orquestração da criação (dono, estado, duplicado, Inventário fora) e da transição (histórico, log, outbox, sem outbox na rejeição) | `PedidoServiceTest` (Mockito) |
| Payloads `order.status-changed` e `order.paid` | `PedidoEventPayloadTest` |
| Mapeamento HTTP do Inventário (`200`, `403`, `404`, `5xx`, rede) | `HttpInventarioTest` com servidor HTTP local |
| Criação e consulta pela API, `400`/`401`/`403`/`404`/`409`/`503`, histórico e outbox no banco, ciclo completo, `order.paid`, concorrência | `PedidoIT` (Testcontainers PostgreSQL e Inventário falso em `HttpServer`) |

O `PedidoIT` tem suporte próprio (JWKS e Inventário falsos, relógio controlável), sem alterar o `BaseServiceIT`.

## Conflitos com os documentos de planejamento

1. **Checklist do cartão, US-27.3 "API de criação de pedido que solicita a reserva ao Inventário".** Se "solicita" quer dizer criar a reserva, contradiz a decisão 1 do C4 §8 (a reserva nasce antes, pela SPA). Seguimos o C4: o Checkout consulta a reserva existente.
2. **Checklist do cartão, US-27.4 "Consumir `reservation.created` para mover o pedido a Reservado".** Com a reserva nascendo antes do pedido, `reservation.created` chega antes de existir pedido, e o consumo de `reservation.*` é da US-32, que depende do Kafka da US-31 (`pom.xml` dela). A confirmação passa a ser síncrona (D3). O C4 §5.3 ainda lista `reservation.created` entre os consumidos pelo Checkout; a US-32 deve decidir se ele continua necessário.
3. **`assento_rotulo` sem fonte.** O modelo de dados e o `order.paid` (§5.4) preveem o rótulo do assento ("Fila C, assento 12"), mas o Inventário não o expõe ao cliente: a reserva só tem `assentoId`, o catálogo não tem assentos e o mapa é só do Organizador. O campo fica nulo (o contrato aceita "ou nulo"), o que é correto para pista mas não para assento numerado. Sugestão: o Inventário incluir `setorNome` e `assentoRotulo` nos itens de `GET /api/inventario/reservas/{id}`, numa história do Inventário ou na US-34, que é quem usa o rótulo no ingresso.
4. **C4 §5.3 "Repositório de Pedidos e Pagamentos [Spring Data JPA]".** O projeto usa JDBC (`JdbcClient`) em todos os serviços e o `pom.xml` não tem JPA. Seguimos o padrão do código.
5. **`BaseServiceIT` e as migrações novas.** O arquivo de decisões do E5 reserva o `BaseServiceIT` à US-31, mas dois testes dele (`emptyDatabaseReceivesBaseMigration` e `restartDoesNotReapplyMigrations`) conferem a lista exata do histórico do Flyway (`"1:true"` na `develop`, `"1:true", "2:true"` na US-31). Qualquer história que acrescente migração precisa atualizar essa lista; com a `V3__pedido.sql`, ela passa a ser `"1:true", "2:true", "3:true"`. A alteração é de duas linhas e conflita trivialmente com a da US-31 (fica a lista com as três versões).

## Risks / Trade-offs

- [Inventário lento ou fora do ar] → timeouts curtos e `503`; nada é gravado. A SPA pode tentar de novo; com a US-28 a nova tentativa será idempotente.
- [Reserva expira entre a consulta e o `COMMIT`] → janela de milissegundos; o pedido nasce `RESERVADO` e a US-32 o leva a `EXPIRADO` pelo `reservation.expired`, como em qualquer outra expiração.
- [Cópia de dados do evento fica desatualizada se o Organizador editar o evento] → aceito: o ingresso reflete o que foi comprado, que é o objetivo das cópias.
- [Sem publicação até a US-31 entrar] → as mensagens ficam pendentes na outbox (e no gauge da US-44) e saem quando o relay existir; nada se perde.

## Migration Plan

`V2__outbox.sql` e `V3__pedido.sql` só criam tabelas novas em `checkout_db`. Se a US-31 entrar antes, a `V2` já estará aplicada com o mesmo conteúdo e checksum, e só a `V3` é nova. Rollback: reverter o PR em um banco descartável (ambiente local); não há dados de produção.
