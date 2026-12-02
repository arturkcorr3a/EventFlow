# Inventário

Catálogo de eventos, lotes e mapas de assentos, com leitura de alto volume. Faz a alocação e a devolução atômicas de assentos, garantindo zero sobre-venda, e publica no Kafka o evento de expiração das reservas temporárias (10 minutos).

## Estrutura

Projeto Spring Boot gerado a partir de [`services/_template`](../_template/) com `scripts/new-service.sh`. Os pacotes em `src/main/java/br/pucrs/eventflow/inventario/` seguem as camadas da [arquitetura C4](../../docs/arquitetura-c4.md) (seção 5):

| Pacote | Papel |
|---|---|
| `api` | Controladores HTTP/WebSocket, sob o prefixo `/api/inventario` |
| `application` | Casos de uso e portas de saída |
| `domain` | Regras de negócio em Java puro (alvo da cobertura mínima de 70%) |
| `persistence` | Acesso ao banco `inventario_db` |
| `messaging` | Consumidores e produtores Kafka |
| `workers` | Tarefas agendadas |
| `config` | Configuração do Spring |

O teste `ArchitectureTest` (ArchUnit) impede dependências fora dessas regras.

Nomes: só os termos de domínio ficam em português (por exemplo, `Reserva`, `Pedido`, `EstadoReserva`), alinhados ao [modelo de dados](../../docs/modelo-dados-conceitual.md). O resto do código (classes técnicas, métodos, variáveis, testes, comentários e mensagens de log) fica em inglês, como em `ReservaRepository` e `PedidoController`.

## Configuração

| Variável | Obrigatória | Padrão | Uso |
|---|---|---|---|
| `DB_URL` | Sim | — | URL JDBC do banco `inventario_db` |
| `DB_USER` | Sim | — | Usuário do banco |
| `DB_PASSWORD` | Sim | — | Senha do banco |
| `PORT` | Não | `8082` | Porta HTTP |
| `KEYCLOAK_ISSUER_URI` | Sim | — | Emissor esperado no `iss` do JWT (`http://localhost:8180/realms/eventflow`) |
| `KEYCLOAK_JWK_SET_URI` | Sim | — | Chaves públicas (JWKS) do realm, para validar a assinatura do JWT |
| `KAFKA_BOOTSTRAP_SERVERS` | Sim | — | Kafka onde o worker do Outbox publica (`kafka:9092` no Compose, `localhost:9094` no host) |
| `IMAGENS_DIR` | Sim | — | Diretório das imagens dos eventos (volume `evento-imagens` no Compose, em `/data/imagens`) |
| `REDIS_HOST`, `REDIS_PORT` | Sim | — | Redis do cache do catálogo (US-21) |
| `REDIS_PASSWORD` | Não | vazio | Senha do Redis (o Compose a passa) |
| `RESERVA_EXPIRATION_INTERVAL` | Não | `1s` | Intervalo entre duas varreduras de reservas vencidas; uma reserva expira até esse tempo depois do prazo (US-24) |

Sem uma variável obrigatória, o serviço não sobe e informa qual está faltando (`RequiredEnvironmentVariables`). Valores de exemplo estão em [`.env.example`](.env.example).

As migrações ficam em `src/main/resources/db/migration` e são aplicadas pelo Flyway na subida. A `V1__base.sql` não cria tabelas; as novas migrações começam em `V2` (eventos, outbox, mapa e lotes nas US-18 a US-20; reservas na `V6`, US-23; índice das reservas ativas por prazo na `V7`, US-24).

## Eventos (US-18)

O Organizador cadastra, edita, publica e cancela eventos. Um evento nasce em `RASCUNHO` e segue `RASCUNHO → PUBLICADO → ENCERRADO`, ou vai a `CANCELADO` a partir de `RASCUNHO` ou `PUBLICADO` (`ENCERRADO` e `CANCELADO` são finais). Só o rascunho pode ser editado ou trocar de imagem.

| Rota | Quem | O que faz |
|---|---|---|
| `POST /api/inventario/organizador/eventos` | `ORGANIZADOR` | Cria um rascunho; o dono é o `sub` do token |
| `GET /api/inventario/organizador/eventos?page=&size=` | `ORGANIZADOR` | Lista os próprios eventos, de qualquer estado (`page` a partir de 0, `size` até 100) |
| `GET` / `PUT /api/inventario/organizador/eventos/{id}` | `ORGANIZADOR` dono | Consulta; altera um rascunho |
| `POST .../{id}/publicar`, `/encerrar`, `/cancelar` | `ORGANIZADOR` dono | Transições de estado |
| `PUT .../{id}/imagem` (`multipart`, parte `arquivo`) | `ORGANIZADOR` dono | Envia a imagem (PNG, JPEG ou WebP, até 2 MiB) |
| `GET /api/inventario/catalogo/eventos` | Público | Lista os eventos `PUBLICADO` por data, com `q`, `cidade`, `categoria`, `de`, `ate`, `page` e `size` (ver "Catálogo" abaixo) |
| `GET /api/inventario/imagens/{nome}` | Público | Entrega a imagem |

Respostas: `401` sem token válido; `403` sem o papel `ORGANIZADOR`; `404` para evento inexistente **ou de outro dono** (igual nos dois casos); `400` com `campos` inválidos; `409` para operação fora do estado; `422` com `pendencias` quando a publicação é recusada; `413` e `415` para imagem grande demais ou de tipo não aceito.

**Publicação.** (a parte do mapa passou a existir na US-19, abaixo) Exige imagem, data no futuro, ao menos um setor (mapa) e ao menos um lote; todas as pendências saem juntas (`SEM_IMAGEM`, `DATA_PASSADA`, `SEM_MAPA`, `SEM_LOTE`). Os setores vêm da US-19 e os lotes da US-20, lidos pela porta `ComposicaoEvento` (`persistence/ComposicaoJdbc`): com imagem, data futura, mapa e ao menos um lote, o evento é publicado.

**Outbox.** Publicar muda o estado e grava `event.published` na tabela `outbox` na mesma transação; o worker `OutboxRelay` (a cada 1 s) publica as linhas pendentes em `inventario.eventos`, com o envelope de [`docs/estrutura-mensageria-kafka.md`](../../docs/estrutura-mensageria-kafka.md), na ordem de `sequencia` e com `FOR UPDATE SKIP LOCKED`. Com o Kafka fora do ar as linhas ficam pendentes e saem quando ele volta (*at-least-once*; o consumidor deduplica por `eventId`). Cancelar e encerrar não publicam mensagem.

**Papéis.** O JWT é validado pelas chaves do realm e cada papel de `realm_access.roles` vira `ROLE_<papel>`. Para testar pelo terminal, dê o papel `ORGANIZADOR` ao usuário no console do Keycloak (http://localhost:8180) e peça um token como em [`services/iam/README.md`](../iam/README.md).

## Mapa de assentos (US-19)

`PUT /api/inventario/organizador/eventos/{id}/mapa` define o mapa inteiro do evento (substitui o anterior, em uma transação); `GET` na mesma rota o devolve. Exige `ORGANIZADOR` dono do evento. O corpo é o mesmo para "gerar por grade" e "importar de um arquivo JSON":

```json
{ "setores": [
  { "nome": "Pista", "tipo": "PISTA", "capacidade": 500 },
  { "nome": "Plateia", "tipo": "NUMERADO", "grade": { "filas": 10, "assentosPorFila": 20 } },
  { "nome": "Camarote", "tipo": "NUMERADO", "filas": [ { "rotulo": "VIP1", "assentos": 6 } ] }
] }
```

Limites: nome do setor único no evento (até 100 caracteres); pista de 1 a 100000; no máximo 200 filas por setor, 500 assentos por fila e 50000 assentos numerados por evento. As filas da grade se chamam `A`, `B`, ..., `Z`, `AA`...; os assentos são numerados de 1 a n e nascem `LIVRE`. Mapa inválido volta `400` com `problemas`.

**Depois da abertura das vendas** (evento `PUBLICADO` ou `aberturaVendasEm` já passada), um novo mapa não pode deixar de conter um assento `RESERVADO` ou `VENDIDO`: a resposta é `409` com `ASSENTO_EM_USO` e os rótulos (`Setor/Fila-número`), e nada muda. Os assentos que permanecem mantêm o `id` e o estado (a identidade é o nome do setor, o rótulo da fila e o número). Eventos `ENCERRADO` ou `CANCELADO` recusam novo mapa (`409`).

A publicação lê os setores de verdade (`persistence/ComposicaoJdbc`); `SEM_MAPA` some quando há setor, e o `setores[]` do `event.published` sai preenchido.

## Lotes de venda (US-20)

Cada setor é vendido em lotes (`preço`, `quantidade`, `inicioVenda`, `fimVenda`), do Organizador dono, em `/api/inventario/organizador/eventos/{id}/lotes`: `POST` cria, `GET` lista com a `situacao` (`VIGENTE`, `AGUARDANDO`, `ESGOTADO` ou `ENCERRADO`), `PUT` e `DELETE` em `/{loteId}` alteram e removem.

- A soma das quantidades dos lotes de um setor não passa da capacidade do setor (`409 CAPACIDADE_EXCEDIDA`) e os períodos de um setor não se sobrepõem, podendo ser contíguos (`409 PERIODO_SOBREPOSTO`). Campos inválidos voltam `400` com `problemas`; o preço tem no máximo duas casas.
- Só se altera ou remove lote sem reservas nem vendas (`quantidadeDisponivel` igual a `quantidade`); senão `409 LOTE_COM_VENDAS`.
- **Lote vigente e virada.** Não há tarefa agendada: o lote em venda é calculado a cada leitura por `domain/LoteVigente`, a partir do relógio e da disponibilidade. Um lote esgotado libera o seguinte mesmo antes da data de início dele; um lote vencido cede ao seguinte que já começou; se o anterior só venceu e o próximo ainda não começou, nada está em venda. Quando uma reserva devolver ingressos (US-24), o lote volta a valer sozinho.
- O mapa (US-19) não pode remover nem mudar o tipo de um setor com lotes (`409 SETOR_COM_LOTES`), nem deixá-lo com capacidade abaixo da soma dos lotes (`409 CAPACIDADE_ABAIXO_DOS_LOTES`).

## Catálogo de alta leitura (US-21)

`GET /api/inventario/catalogo/eventos` (público) aceita os filtros combináveis `q` (o nome contém o texto, sem diferenciar maiúsculas; `%` e `_` valem como texto), `cidade` e `categoria` (iguais, sem diferenciar maiúsculas) e `de` e `ate` (instantes ISO: `dataHora >= de` e `< ate`), mais `page` (de 0) e `size` (1 a 100). `GET /api/inventario/catalogo/eventos/{id}` mostra o evento e, por setor, `assentosLivres` (só setor numerado), `loteVigente` (nome, preço, quantidade disponível) e `disponivel`; só eventos `PUBLICADO` (os demais dão `404`).

**Cache.** As duas leituras vêm do Redis (`inventario:catalogo:v<versão>:...`, TTL de 60 s na lista e 30 s no detalhe). A *versão* é um contador (`inventario:catalogo:versao`): incrementá-lo invalida tudo de uma vez, e é o que `CatalogoInvalidador` faz **depois do commit** ao publicar, encerrar ou cancelar evento, redefinir o mapa e criar, alterar ou remover lote (uma transação desfeita não invalida). Se o Redis cair, o catálogo responde direto do banco, e o Redis não entra no `/actuator/health`. As reservas (US-23) também chamam o `CatalogoInvalidador`, então a disponibilidade mostrada acompanha as reservas; de qualquer forma, a reserva é sempre confirmada no banco, e o cache nunca causa sobre-venda. O "modelo de leitura" é o conjunto `CatalogoService` + `CatalogoRepository` + cache, sem tabela separada.

## Reservas (US-23)

O Cliente reserva assentos de setores numerados e lugares de setores de pista de um evento `PUBLICADO` com vendas abertas. Contrato completo na spec [`reserva-assentos`](../../openspec/specs/reserva-assentos/spec.md).

| Rota | Quem | O que faz |
|---|---|---|
| `POST /api/inventario/reservas` | Autenticado; o cliente é o `sub` do token | Reserva tudo ou nada os assentos (`assentoIds`) e as quantidades de pista (`pista: [{setorId, quantidade}]`) de um evento (`eventoId`), no máximo 10 lugares no total: `201` com a reserva `ATIVA` (`expiraEm` = criação + 10 min) |
| `GET /api/inventario/reservas/{id}` | Dono da reserva | Consulta a reserva |
| `POST /api/inventario/reservas/{id}/cancelamento` | Dono da reserva | Desiste de uma reserva `ATIVA` no prazo: `200` com a reserva `CANCELADA`, assentos e lotes devolvidos, `reservation.cancelled` na outbox e o catálogo invalidado, tudo numa transação (US-25) |

Erros no corpo `ErroResponse`: `400` `RESERVA_INVALIDA`, `404` `EVENTO_NAO_ENCONTRADO` ou `RESERVA_NAO_ENCONTRADA`, `403` `RESERVA_DE_OUTRO_USUARIO`, `422` `RESERVA_RECUSADA` (evento fora de venda ou lugar de outro evento), `409` `LUGARES_INDISPONIVEIS` com `assentosEmConflito` e `setoresSemDisponibilidade` e `409` `RESERVA_ENCERRADA` ao cancelar uma reserva paga, expirada, já cancelada ou vencida.

**Zero sobre-venda.** Os assentos são travados com `FOR UPDATE SKIP LOCKED` (quem disputa um assento já travado recebe `409` na hora, sem esperar) e só passam de `LIVRE` a `RESERVADO` por escrita condicional; os lotes são travados em ordem de `id` e decrementados sem ficar negativos. Cada lugar recebe o preço do lote vigente (`LoteVigente`, US-20); se ele esgota no meio da reserva, os lugares restantes vão para o lote liberado. A reserva grava `reservation.created` na `outbox` na mesma transação, o `OutboxRelay` a publica em `inventario.reservas`, e o cache do catálogo é invalidado depois do commit.

**Expiração (US-24).** O worker `ReservaExpirationWorker` varre, a cada `RESERVA_EXPIRATION_INTERVAL`, as reservas `ATIVA` com `expira_em` vencido (`FOR UPDATE SKIP LOCKED`, então várias instâncias podem rodar juntas) e, numa transação, as passa a `EXPIRADA`, devolve os assentos a `LIVRE` e os lugares aos lotes, grava `reservation.expired` na outbox e invalida o cache do catálogo. O prazo está no banco, então um reinício do serviço não perde nenhuma expiração. `EXPIRADA` e `CANCELADA` são finais, e uma reserva vencida não pode mais ser confirmada.

## Confirmação do pagamento (US-32)

O Inventário consome `checkout.pedidos` no grupo `inventario` (spec [`consistencia-pedido`](../../openspec/specs/consistencia-pedido/spec.md)). Só `order.paid` é tratado; `order.status-changed` e os demais tipos são ignorados sem gravar nada.

- **Prazo pelo instante do pagamento (US-30).** "No prazo" quer dizer `pagoEm` (campo obrigatório do `order.paid`) anterior a `expira_em` da reserva, e não o instante do consumo: um pagamento feito no prazo e entregue com atraso pequeno confirma a reserva enquanto ela ainda estiver `ATIVA` (o worker de expiração ainda não a fechou). O Checkout só aprova até 10 s antes do prazo e estorna a aprovação tardia (design D1 e D2 da [US-30](../../openspec/changes/archive/2026-12-02-us-30-pagar-pedido/design.md)).
- **Venda.** Com a reserva `ATIVA` e paga no prazo, numa transação: trava a reserva (espera o worker de expiração, se ele estiver com ela) e os assentos em ordem de `id`, passa os assentos de `RESERVADO` a `VENDIDO` e a reserva a `CONFIRMADA`. Os lotes não mudam, pois os lugares já saíram deles na reserva, e o catálogo também não, porque só conta assentos `LIVRE`. Nenhum evento é publicado: o contrato de mensageria não tem um tipo para a confirmação.
- **Conflito.** Se a reserva estiver `EXPIRADA`, `CANCELADA`, `ATIVA` com pagamento feito depois do prazo (`estado=ATIVA_VENCIDA`; o rótulo é da US-32, quando queria dizer "consumida depois do prazo") ou não existir, nada é vendido de novo: o serviço escreve um `WARN` com pedido, reserva e estado, incrementa `eventflow_reserva_pagamento_conflito_total{estado=...}` (em `/actuator/prometheus`, depois do commit) e conclui a mensagem, sem retentativa nem DLT. É a detecção do caso residual da corrida entre pagamento e expiração (Kafka ou relay parados por mais que a margem do Checkout); não há evento de volta ao Checkout, e o estorno desse caso é manual. Uma reserva já `CONFIRMADA` não é conflito e não muda.
- **Idempotência.** O `eventId` vai para `evento_processado` (`V8__evento_processado.sql`, consumidor `inventario`) na mesma transação da venda ou do registro do conflito; a mensagem repetida é descartada.
- **Falhas.** Confirmação do offset por mensagem, depois do commit. Falha transitória: 3 retentativas com espera de 1 s, 2 s e 4 s (`consumer.retry.*` no `application.yaml`) e, depois, `checkout.pedidos.DLT` na mesma partição. JSON inválido, `schemaVersion` diferente de 1 ou mensagem sem `pedidoId`, `reservaId` ou `pagoEm` (ISO 8601) vão direto para a DLT.
- **Testes.** Os listeners ficam desligados por padrão nos testes (`src/test/resources/application.properties`); o `IntegrationTestSupport` os liga contra o Kafka do Testcontainers, e o `ConfirmacaoPagamentoIT` cobre a venda, os conflitos, a idempotência e as DLTs.

## Executar localmente

O [`docker-compose.yml`](../../docker-compose.yml) da raiz sobe o serviço com o banco e as demais dependências (passo a passo no [README da raiz](../../README.md#ambiente-local)):

```bash
docker compose up -d --wait inventario
curl http://localhost:8082/actuator/health
```

Para rodar o serviço fora do contêiner (pela IDE ou com o Maven), suba as dependências pelo Compose e pare o contêiner do serviço, que usa a mesma porta. O [`.env.example`](.env.example) já aponta para o PostgreSQL do Compose:

```bash
docker compose up -d --wait inventario && docker compose stop inventario
set -a; source .env.example; set +a
./mvnw spring-boot:run
```

Os logs saem em JSON (formato ECS), uma linha por entrada.

## Verificações

| Comando | O que faz |
|---|---|
| `./mvnw spotless:apply` | Formata o código (google-java-format) |
| `./mvnw spotless:check checkstyle:check` | Lint, como na pipeline |
| `./mvnw test` | Testes unitários e regras de arquitetura |
| `./mvnw verify` | Unitários, integração com Testcontainers (requer Docker) e cobertura do domínio |
| `docker build -t eventflow-inventario .` | Imagem do serviço |
