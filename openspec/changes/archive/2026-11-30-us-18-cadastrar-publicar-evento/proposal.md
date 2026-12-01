# Proposal

## Why

A US-18 ([cartão no Trello](https://trello.com/c/oNVAllsW)) pede que o Organizador cadastre um evento e o publique quando estiver pronto, para abrir as vendas. É a primeira história do épico E3 e a raiz do módulo de Inventário: mapas (US-19), lotes (US-20), catálogo (US-21), reservas (E4) e a Telemetria (que consome `event.published`) dependem de existir um `EVENTO` com estado e dono. Hoje o `services/inventario` é só o esqueleto da US-11: pacotes vazios, sem segurança, sem Kafka e sem tabelas.

Critérios de aceitação da história:

1. O evento tem nome, descrição, data e hora, local, imagem e data de abertura das vendas.
2. Estados: Rascunho, Publicado, Encerrado, Cancelado. Só eventos Publicados aparecem no catálogo.
3. Um evento só pode ser publicado com pelo menos um lote e um mapa (ou capacidade de pista) definidos.
4. Publicar emite o evento `event.published` no Kafka.

## What Changes

- **Inventário, domínio:** entidade `Evento` com a máquina de estados `RASCUNHO → PUBLICADO → ENCERRADO` (e `CANCELADO` a partir de `RASCUNHO` e `PUBLICADO`), com validação dos campos e das transições.
- **Inventário, API do Organizador** (`/api/inventario/organizador/eventos`): criar, listar os próprios, consultar, editar (só em rascunho), publicar, cancelar, encerrar e enviar a imagem. Exige token JWT com o papel `ORGANIZADOR`, e cada evento só é visível e alterável pelo dono (`sub` do token).
- **Inventário, leitura pública mínima** (`GET /api/inventario/catalogo/eventos`): lista paginada só dos eventos `PUBLICADO`, sem busca, filtros nem cache, que ficam com a US-21. Existe para que o critério "só Publicados aparecem no catálogo" seja verificável nesta história.
- **Regra de publicação:** o domínio exige ao menos um setor (mapa ou pista) e um lote. Como setores e lotes só nascem nas US-19 e US-20, o Inventário passa a depender de uma porta `ComposicaoEvento`, cuja implementação provisória não encontra nenhum, e a publicação de verdade só fica possível quando as duas histórias a substituírem (ver `design.md`, D5).
- **Publicação no Kafka:** tabela `outbox` no `inventario_db`, gravada na mesma transação que muda o evento para `PUBLICADO`, e um worker que publica as linhas pendentes em `inventario.eventos` com o envelope e o esquema `event.published` de `docs/estrutura-mensageria-kafka.md`.
- **Imagem do evento:** upload validado (tipo, tamanho) gravado em volume local do Inventário e servido publicamente; MinIO fica fora (D6).
- **Segurança mínima no Inventário:** validação do JWT do Keycloak e mapeamento dos papéis do realm, nos mesmos moldes do IAM (US-12). Cobre só as rotas desta história (D4).
- **SPA:** páginas "Meus eventos" (lista) e formulário de evento do Organizador, sob `/organizador/eventos`.
- **Documentos:** `docs/arquitetura-c4.md` (§5.2), `services/inventario/README.md` e `frontend/README.md`.

Fora do escopo: setores, filas, assentos e mapa (US-19); lotes (US-20); busca, filtros, cache e página pública do evento (US-21); reservas (E4); consequências do cancelamento de um evento já publicado sobre reservas e pedidos (E4 e E5); encerramento automático depois da data do evento; RBAC em todos os serviços, regras por papel no gateway e ocultação de menus na SPA (US-14); aprovação e suspensão de organizadores (US-15); o worker do Outbox do Checkout e da Emissão e a retentativa com DLT do consumo (US-31, US-32).

## Capabilities

### New Capabilities

- `eventos`: ciclo de vida do evento no Inventário: campos, estados e transições, propriedade do Organizador, regra de publicação e a leitura pública dos eventos publicados.
- `imagem-evento`: upload, validação, armazenamento e entrega pública da imagem do evento.
- `outbox-inventario`: gravação transacional de eventos de domínio na `outbox` do Inventário e sua publicação no Kafka (`event.published` agora; as demais famílias de evento do Inventário entram nas US-23 a US-25).
- `spa-organizador-eventos`: telas do Organizador para listar, criar, editar e publicar eventos.

### Modified Capabilities

Nenhuma. As rotas novas da SPA e as variáveis novas do Inventário entram como requisitos das capabilities novas, sem alterar o texto de `spa-base`, `servico-base` nem `ambiente-local`.

## Impact

- **Inventário (`services/inventario`):** dependências `spring-boot-starter-security-oauth2-resource-server`, `spring-kafka` e as de teste correspondentes (Testcontainers Kafka); migrações `V2__evento.sql` e `V3__outbox.sql`; variáveis obrigatórias novas `KEYCLOAK_ISSUER_URI`, `KEYCLOAK_JWK_SET_URI`, `KAFKA_BOOTSTRAP_SERVERS` e `IMAGENS_DIR` (o compose já passa as três primeiras); código nas camadas `domain`, `application`, `persistence`, `messaging`, `workers`, `api` e `config`.
- **API:** rotas novas sob `/api/inventario/**`, que o gateway já roteia; o limite de tamanho de upload é do Inventário. O CORS do gateway já aceita `POST`, `PUT` e `PATCH`.
- **Compose:** volume nomeado `evento-imagens` montado no contêiner do Inventário, e `IMAGENS_DIR`.
- **SPA (`frontend`):** novas páginas, rotas e testes; nenhuma dependência nova prevista.
- **Documentos:** `docs/arquitetura-c4.md` §5.2 e `docs/estrutura-mensageria-kafka.md` (estado de implementação, seção 8: o produtor do `event.published` passa a existir).
- **Outras histórias e pessoas:**
  - US-13 e US-14 (Artur, US-13 já atribuída): ambas mexem em validação de JWT e papéis. Esta mudança copia o padrão do IAM no Inventário para não esperar por elas; **combinar com o Artur** antes de implementar, para reaproveitar o conversor de papéis se ele já existir e evitar dois formatos.
  - US-19 e US-20: substituem a implementação provisória de `ComposicaoEvento` e passam a preencher `setores[]` do `event.published`.
  - US-21: evolui a listagem pública mínima desta história (filtros, busca, cache).
  - US-31: generaliza o worker do Outbox; o do Inventário nasce aqui.
