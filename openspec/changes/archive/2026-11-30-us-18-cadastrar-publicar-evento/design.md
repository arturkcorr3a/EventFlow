# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/eventos`, `specs/imagem-evento`, `specs/outbox-inventario` e `specs/spa-organizador-eventos`.

Estado atual que molda a abordagem (observado em `origin/develop`):

- **`services/inventario`** é o esqueleto da US-11: Spring Boot 4.1 com `spring-boot-starter-jdbc` e Flyway (sem JPA), `RequiredEnvironmentVariables` com só `DB_*`, `ArchitectureTest`, `BaseServiceIT` e pacotes vazios com `package-info.java`. Não tem segurança, Kafka, tabelas (`V1__base.sql` não cria nada) nem upload.
- **Compose:** o Inventário já recebe `KEYCLOAK_ISSUER_URI`, `KEYCLOAK_JWK_SET_URI`, `KAFKA_BOOTSTRAP_SERVERS` (`kafka:9092`) e as variáveis do Redis (reservadas). Os tópicos, inclusive `inventario.eventos` (3 partições), são criados pelo `kafka-init`. Não há volume para imagens.
- **IAM (US-12)** tem o padrão a copiar: `SecurityConfig` com `oauth2ResourceServer().jwt()`, `IamApplication` sem JPA, repositório `Jdbc*`, ITs com servidor JWKS de teste. Roles chegam em `realm_access.roles`; o IAM só os lista, não os converte em authorities.
- **Documentos de planejamento:** `modelo-dados-conceitual.md` §5 define `EVENTO` (com `categoria` e `cidade`, usadas depois pelos filtros da US-21) e a `OUTBOX`; `estrutura-mensageria-kafka.md` §5.1 define o payload do `event.published`; `arquitetura-c4.md` §5.2 prevê o Controlador e o Caso de Uso de Catálogo e Eventos e o Worker do Outbox do Inventário. Nada disso conflita com esta mudança; as lacunas encontradas estão em D5, D6 e D7.
- **Gateway:** já roteia `/api/inventario/**` sem reescrever o caminho, repassa `Authorization` e aceita `POST`, `PUT` e `PATCH` no CORS. Não valida JWT (US-13/14).

## Goals / Non-Goals

**Goals:**

- Cobrir os quatro critérios da US-18 com testes automatizados, inclusive a emissão real no Kafka (Testcontainers) e a restrição ao dono.
- Deixar a regra de publicação correta desde já, sem criar tabelas das US-19 e US-20.
- Não bloquear nem duplicar o trabalho de JWT/RBAC da US-13/US-14.

**Non-Goals:**

- Setores, assentos, lotes, busca, filtros e cache de leitura.
- Efeitos do cancelamento sobre reservas e pedidos; encerramento automático por data.
- Armazenamento de objetos (MinIO) e redimensionamento de imagens.

## Decisions

### D1. Máquina de estados no domínio, sem Spring

`domain/Evento` (Java puro) guarda os campos e o `EstadoEvento`, e expõe `publicar(Composicao, Instant agora)`, `encerrar()`, `cancelar()` e `alterar(...)`, que validam a transição e as regras e lançam exceções de domínio (`TransicaoInvalidaException`, `PublicacaoNegadaException` com a lista de pendências, `EventoInvalidoException`). O relógio entra como parâmetro, para testes sem `Instant.now()`. A tabela de transições é uma constante testada caso a caso, incluindo todas as combinações inválidas. É o alvo dos 70% de cobertura do `domain`.

### D2. Rotas separadas por quem chama

Escrita e consultas do dono ficam em `/api/inventario/organizador/**`, e a leitura pública em `/api/inventario/catalogo/**` e `/api/inventario/imagens/**`. A separação permite proteger por prefixo (`/organizador/**` exige `ORGANIZADOR`), e `catalogo` e `imagens` são públicos. Os caminhos seguem a convenção `/api/<servico>/...` do gateway. O `organizadorUsuarioId` nunca vem do corpo: é sempre o `sub` do token.

*Alternativa descartada:* uma só rota `/api/inventario/eventos` com regras por método e estado. Mistura público e privado no mesmo recurso e dificulta o cache da US-21.

### D3. Persistência com JDBC e leitura paginada por consulta própria

Segue o IAM: `persistence/JdbcEventoRepository` com `JdbcClient`, sem JPA. A listagem usa `LIMIT/OFFSET` com contagem total, e a ordem é fixa (mais recente primeiro para o dono; `data_hora` crescente no catálogo). `V2__evento.sql` cria `evento` com os campos de `docs/modelo-dados-conceitual.md` §5, `estado` como `text` com `CHECK` dos quatro valores, `organizador_usuario_id uuid not null` e índices em `(organizador_usuario_id, criado_em desc)` e em `(estado, data_hora)` parcial para `PUBLICADO`. Concorrência: a mudança de estado usa `UPDATE ... WHERE id = ? AND estado = ?` e confere a contagem, de modo que duas publicações simultâneas resultam em uma só linha na `outbox`.

### D4. Segurança mínima no Inventário, no mesmo formato do IAM

`config/SecurityConfig` valida o JWT (JWKS, emissor, expiração) e usa um `JwtAuthenticationConverter` que transforma cada papel de `realm_access.roles` em `ROLE_<papel>`. Regras: `/actuator/**`, `/error`, `/api/inventario/catalogo/**` e `/api/inventario/imagens/**` públicos; `/api/inventario/organizador/**` exige `ROLE_ORGANIZADOR`; qualquer outra rota exige autenticação. `401` e `403` seguem o padrão do Spring Security, sem corpo com detalhes internos. As variáveis `KEYCLOAK_*` entram em `RequiredEnvironmentVariables` e no `.env.example`.

Esta é a parte que **encosta nas US-13 e US-14** (Artur): a US-14 vai pedir o mesmo em todos os serviços. Para não esperar, a US-18 faz o mínimo local e fecha só as rotas dela. Antes de implementar, combinar com o Artur: se o conversor de papéis já existir na branch da US-13, reaproveitar o mesmo formato (nome do bean e prefixo `ROLE_`), e a US-14 depois só generaliza as regras. Duplicar o `SecurityConfig` em cada serviço é aceitável porque cada serviço é um projeto Maven independente, como já decidiu a US-11.

### D5. Regra de publicação por uma porta, com implementação provisória

O critério 3 exige "pelo menos um lote e um mapa (ou capacidade de pista)", mas `SETOR` e `LOTE` só nascem nas US-19 e US-20, que ainda não existem nem estão atribuídas. Decisão: o domínio declara a regra e a `application` a alimenta por uma porta `ComposicaoEvento` (`List<SetorResumo> setores(eventoId)` e `boolean possuiLote(eventoId)`). A implementação desta mudança, `ComposicaoVazia`, devolve lista vazia e `false`. Consequências:

- A regra e todos os caminhos de publicação ficam testados agora, nos unitários e nos ITs com uma implementação de teste da porta, sem tabelas falsas.
- Em execução real, **nenhum evento pode ser publicado até as US-19 e US-20 entregarem a implementação JDBC** (`setor` e `lote`). É o comportamento correto para o critério, e o catálogo está vazio de qualquer forma. Fica registrado como pendência de passagem de bastão nas duas histórias, e o cenário "Implementação provisória da composição" a documenta como requisito.
- `setores[]` do `event.published` vem da mesma porta, então o payload já sai no formato definitivo.

*Alternativa descartada:* criar `setor` e `lote` mínimos aqui. Invade o desenho das US-19 e US-20 (grade de assentos, importação JSON, sequência de lotes) e as obrigaria a migrar tabelas já usadas.
*Alternativa descartada:* ignorar a regra até as duas histórias. Descumpre o critério 3 e deixaria publicar eventos sem mapa.

### D6. Imagem em disco local, sem MinIO

O critério e o item US-18.3 aceitam "armazenamento local ou MinIO". Local, porque o ambiente não tem MinIO, o C4 já usa volume Docker para os PDFs da Emissão (`ingressos-pdf`), e o volume basta para o produto. Um volume nomeado `evento-imagens` é montado em `IMAGENS_DIR` (padrão do Compose `/data/imagens`).

- **Validação:** tipo detectado pelos *magic bytes* (PNG, JPEG, WebP), limite de 2 MiB aplicado pelo Spring (`spring.servlet.multipart.max-file-size` e `max-request-size`) e conferido no código; o nome do cliente é descartado; o arquivo é gravado em arquivo temporário e movido com `ATOMIC_MOVE`, para não deixar arquivo parcial.
- **Entrega:** `GET /api/inventario/imagens/{nome}` lê só nomes que casam `^[0-9a-f-]{36}\.(png|jpg|webp)$`, o que elimina travessia de diretório sem depender de normalização de caminho. `Cache-Control: public, max-age=31536000, immutable`, porque cada envio gera um nome novo.
- **Substituição:** o arquivo anterior é apagado depois de gravar o novo e atualizar o evento. Se a atualização do banco falhar, o novo é removido.
- **Limitação:** o volume local não é compartilhado entre réplicas do Inventário. Aceito, porque o Compose roda uma instância; a migração para MinIO ou S3 troca só a implementação da porta `ArmazenamentoImagem`.
- **Gateway:** repassa o corpo `multipart` em *streaming*; o limite de tamanho é do Inventário, que responde `413`.

### D7. Outbox e worker de publicação no Inventário

`V3__outbox.sql` cria `outbox` com as colunas do modelo (`sequencia bigserial unique`, `id uuid pk`, `agregado_tipo`, `agregado_id`, `tipo_evento`, `payload jsonb`, `criado_em`, `publicado_em`) e um índice parcial em `sequencia where publicado_em is null`. `application/PublicarEventoService` roda em uma só transação: `UPDATE` condicional do estado, leitura da composição e `INSERT` na `outbox`. O Kafka nunca é chamado dentro dela (Dual-Write).

`workers/OutboxRelay` (`@Scheduled`, intervalo fixo configurável, padrão 1 s) lê um lote (50 linhas) com `FOR UPDATE SKIP LOCKED` ordenado por `sequencia`, publica cada uma de forma síncrona (`KafkaTemplate.send(...).get(timeout)`) e marca `publicado_em` na mesma transação. Se o envio falhar, a transação desfaz as marcações das linhas daquele lote, a falha vai para o log e o ciclo seguinte tenta de novo. Produtor com `acks=all`, `enable.idempotence=true` e chave `aggregateId`. O envelope segue a seção 4 de `estrutura-mensageria-kafka.md`, e o `eventId` é o `outbox.id`, que o consumidor (Telemetria, no futuro) grava em `EVENTO_PROCESSADO`. A serialização do envelope fica em `messaging/` (classe sem Spring), para que o contrato seja testado sem Kafka.

Escolhi manter linhas publicadas na tabela (só com `publicado_em`), como o modelo prevê, e deixar a limpeza para a US-31/US-44. O worker é genérico por `tipo_evento` e `agregado_tipo`, então as US-23 a US-25 só inserem linhas novas; `US-31` generaliza a retentativa, as métricas de pendentes e o equivalente no Checkout.

Nota de configuração: o tópico é fixo (`inventario.eventos`) para `agregado_tipo = EVENTO`; a escolha do tópico por tipo de agregado fica numa tabela estática no código, de onde as US-23 a US-25 acrescentam `RESERVA → inventario.reservas`.

### D8. Edição só em rascunho; cancelar publicado sem evento

Nome, data e local de um evento publicado são copiados por valor para pedidos e ingressos (`modelo-dados-conceitual.md`, princípio 4), então editar depois de publicar exigiria um evento de alteração que o documento de mensageria não define. Decisão: só `RASCUNHO` é editável. Cancelar um `PUBLICADO` é permitido, mas **nesta história não emite evento** e não toca reservas nem pedidos: o documento de mensageria não tem um `event.cancelled`, e o efeito sobre compras já feitas (estorno) é decisão de E4/E5, na linha do ponto 1 das lacunas do modelo de dados. Fica como pendência explícita, e o evento cancelado simplesmente sai do catálogo.

### D9. Erros da API

Corpo padronizado para `400`, `409` e `422` com `{ "codigo": "...", "mensagem": "...", "campos" | "pendencias": [...] }`, em português para o usuário final e com `codigo` estável para a SPA. `404` do evento de outro dono é idêntico ao de evento inexistente (mesmo corpo). Nenhum erro devolve nome de classe, SQL ou caminho do servidor.

### D10. SPA

Três páginas novas em `frontend/src/pages/organizador/`, sobre o `AuthProvider` e o cliente `api` existentes. O formulário usa estado local do React, sem biblioteca de formulários nova. Mensagens de erro vêm de `codigo` e `campos` da API. Datas: `datetime-local` convertido para ISO com o fuso do navegador. Sem sessão, o convite com "Entrar" é o mesmo componente da página de perfil. Não decodifica o token para esconder menus: isso é da US-14, e aqui a API é quem recusa com `403`. A tela de referência é a do Organizador no Figma (`O-nn` com US-18 no nome); consultar antes de implementar, e, se a cota do MCP do Figma estiver esgotada, seguir o layout dos componentes já existentes e registrar a divergência.

## Risks / Trade-offs

- **[Publicação impossível em execução real até as US-19/20]** → é a leitura correta do critério 3; documentado em D5, no README do Inventário e nos cartões das US-19 e US-20 (comentário). Os testes de ponta a ponta usam uma implementação de teste da porta.
- **[Conflito de formato com o JWT/RBAC do Artur]** → combinar antes de começar (D4); a mudança é pequena e isolada em `config/`, então ajustar depois é barato.
- **[Dois produtores de verdade sobre a mesma tabela `outbox` em duas instâncias]** → `SKIP LOCKED` (D7) e IT com duas instâncias do worker.
- **[Entrega *at-least-once* duplica mensagens]** → esperado; o consumidor é idempotente por `eventId` (US-42), e o IT documenta que o `eventId` se mantém numa reentrega.
- **[Volume local de imagens não escala entre réplicas]** → aceito para o escopo (D6), porta `ArmazenamentoImagem` isola a troca.
- **[Upload sem antivírus nem reprocessamento da imagem]** → só tipos de imagem por *magic bytes*, entrega com `Content-Type` fixo do tipo detectado e `X-Content-Type-Options: nosniff`, o que impede o navegador de executar conteúdo disfarçado. Redimensionar e remover metadados ficam como melhoria.
- **[Cancelamento de evento publicado sem consequência para quem já reservou]** → fora do escopo e registrado em D8 para as histórias de E4/E5.

## Migration Plan

Sem dados em produção. `V2` e `V3` são aditivas; o rollback é reverter o PR e recriar o ambiente (`docker compose down -v` apaga o volume de imagens e o banco). O volume `evento-imagens` é novo no Compose, então quem já subiu o ambiente só precisa de `docker compose up -d --wait`.

## Open Questions

- **O Artur já tem o conversor de papéis (US-13)?** Decide se D4 reaproveita ou cria. Responder antes de implementar.
- **Qual tela do Figma (`O-nn`) cobre a US-18?** Definir ao abrir a página `2 · Organizador`.
- **Quem pega as US-19 e US-20?** A publicação em execução real só fica útil com elas; vale combinar a ordem com o grupo.
