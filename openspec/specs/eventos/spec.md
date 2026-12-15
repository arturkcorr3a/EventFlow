# eventos Specification

## Purpose

Define o ciclo de vida do evento no Inventário (`EVENTO`): seus campos, os estados e as transições, a propriedade do Organizador, a regra de publicação e a leitura pública dos eventos publicados.

## Requirements

### Requirement: Cadastro de evento em rascunho
O Inventário DEVE (MUST) permitir que um Organizador autenticado cadastre um evento por `POST /api/inventario/organizador/eventos`, com `nome`, `descricao`, `categoria`, `dataHora`, `local`, `cidade` e `aberturaVendasEm`. O evento nasce no estado `RASCUNHO`, com um `id` UUID gerado pelo serviço, sem imagem e com `organizadorUsuarioId` igual ao `sub` do token, e a resposta é `201` com o evento criado. O Inventário DEVE (MUST) recusar com `400` e a lista dos campos inválidos um corpo com campo obrigatório vazio, `nome` acima de 150 caracteres, `descricao` acima de 4000 caracteres ou `aberturaVendasEm` posterior a `dataHora`.

#### Scenario: Organizador cadastra um evento
- **QUANDO** um Organizador envia o corpo completo e válido com um access token válido
- **ENTÃO** o Inventário responde `201` com o evento em estado `RASCUNHO`
- **E** o `organizadorUsuarioId` é o `sub` do token, e não um valor do corpo

#### Scenario: Campo obrigatório ausente
- **QUANDO** o corpo não traz `nome`
- **ENTÃO** o Inventário responde `400` citando o campo `nome` e não grava nenhum evento

#### Scenario: Abertura das vendas depois do evento
- **QUANDO** `aberturaVendasEm` é posterior a `dataHora`
- **ENTÃO** o Inventário responde `400` citando `aberturaVendasEm` e não grava nenhum evento

### Requirement: Estados e transições do evento
O evento DEVE (MUST) estar sempre em um dos estados `RASCUNHO`, `PUBLICADO`, `ENCERRADO` ou `CANCELADO`, e só mudar de estado pelas transições `RASCUNHO → PUBLICADO` (publicar), `PUBLICADO → ENCERRADO` (encerrar), `RASCUNHO → CANCELADO` e `PUBLICADO → CANCELADO` (cancelar), pelas rotas `POST /api/inventario/organizador/eventos/{id}/publicar`, `/encerrar` e `/cancelar`. `ENCERRADO` e `CANCELADO` são finais. Uma transição fora desta lista DEVE (MUST) ser recusada com `409` e deixar o evento como estava.

#### Scenario: Encerrar um evento publicado
- **QUANDO** o dono chama `/encerrar` em um evento `PUBLICADO`
- **ENTÃO** o evento passa a `ENCERRADO`

#### Scenario: Cancelar um rascunho
- **QUANDO** o dono chama `/cancelar` em um evento `RASCUNHO`
- **ENTÃO** o evento passa a `CANCELADO`

#### Scenario: Transição inválida
- **QUANDO** o dono chama `/publicar` em um evento `CANCELADO`
- **ENTÃO** o Inventário responde `409` e o evento continua `CANCELADO`

#### Scenario: Estado final não muda
- **QUANDO** o dono chama `/cancelar` em um evento `ENCERRADO`
- **ENTÃO** o Inventário responde `409` e o evento continua `ENCERRADO`

### Requirement: Edição só em rascunho
O Inventário DEVE (MUST) aceitar a alteração dos campos do evento por `PUT /api/inventario/organizador/eventos/{id}` somente quando o evento estiver em `RASCUNHO`, aplicando as mesmas validações do cadastro. Em qualquer outro estado, a resposta DEVE (MUST) ser `409`, sem alterar o evento, porque nome, data e local de um evento publicado são copiados para pedidos e ingressos.

#### Scenario: Edição de rascunho
- **QUANDO** o dono altera o `nome` de um evento `RASCUNHO`
- **ENTÃO** o Inventário responde `200` com o novo nome e o estado continua `RASCUNHO`

#### Scenario: Edição de evento publicado
- **QUANDO** o dono tenta alterar um evento `PUBLICADO`
- **ENTÃO** o Inventário responde `409` e os campos não mudam

### Requirement: Organizador só acessa os próprios eventos
O Inventário DEVE (MUST) permitir consultar, editar, publicar, encerrar, cancelar e enviar imagem somente ao Organizador cujo `sub` é o `organizadorUsuarioId` do evento. Para outro Organizador, a resposta DEVE (MUST) ser `404`, igual à de um evento inexistente, para não revelar que o identificador existe. `GET /api/inventario/organizador/eventos` DEVE (MUST) listar só os eventos do próprio chamador, em todos os estados, de forma paginada (`page` e `size`, com `size` de no máximo 100), do mais recente para o mais antigo.

#### Scenario: Outro Organizador tenta alterar o evento
- **QUANDO** um Organizador chama `PUT` em um evento cujo dono é outro Organizador
- **ENTÃO** o Inventário responde `404` e o evento não muda

#### Scenario: Lista só os próprios eventos
- **QUANDO** dois Organizadores têm eventos e um deles chama `GET /api/inventario/organizador/eventos`
- **ENTÃO** a resposta traz apenas os eventos dele, de qualquer estado

#### Scenario: Paginação
- **QUANDO** o Organizador tem 25 eventos e chama a lista com `size=10`
- **ENTÃO** a resposta traz 10 eventos, o total de 25 e o número de páginas

### Requirement: Rotas do Organizador exigem papel e token
O Inventário DEVE (MUST) validar o access token pelas chaves públicas (JWKS) do Keycloak, o emissor e a expiração, e responder `401` a toda chamada às rotas de `/api/inventario/organizador/**` sem token válido e `403` a quem tem token válido sem o papel `ORGANIZADOR` (lido de `realm_access.roles`). Os papéis `ADMIN` e `OPERADOR` não substituem `ORGANIZADOR` nestas rotas.

#### Scenario: Sem token
- **QUANDO** `POST /api/inventario/organizador/eventos` é chamado sem o cabeçalho `Authorization`
- **ENTÃO** o Inventário responde `401` e não grava nada

#### Scenario: Cliente tenta cadastrar
- **QUANDO** um usuário com token válido e só o papel `CLIENTE` chama `POST /api/inventario/organizador/eventos`
- **ENTÃO** o Inventário responde `403` e não grava nada

#### Scenario: Token de outro emissor
- **QUANDO** o token foi assinado por outra chave ou emitido por outro emissor
- **ENTÃO** o Inventário responde `401`

### Requirement: Regra de publicação
O Inventário DEVE (MUST) publicar um evento somente quando ele estiver em `RASCUNHO`, tiver imagem, `dataHora` no futuro e, segundo a porta `ComposicaoEvento`, ao menos um setor (numerado ou de pista) e ao menos um lote. Quando alguma condição falhar, a resposta DEVE (MUST) ser `422` listando todas as condições não atendidas, e o evento continua `RASCUNHO`. Enquanto a implementação de `ComposicaoEvento` for a provisória (US-19 e US-20 ainda não entregues), ela informa que não há setor nem lote.

#### Scenario: Publicação completa
- **QUANDO** o dono publica um `RASCUNHO` com imagem, data futura, um setor e um lote
- **ENTÃO** o Inventário responde `200` com o evento `PUBLICADO`

#### Scenario: Evento sem lote nem mapa
- **QUANDO** o dono publica um `RASCUNHO` completo, mas sem setor e sem lote
- **ENTÃO** o Inventário responde `422` citando a falta de mapa e a falta de lote
- **E** o evento continua `RASCUNHO` e nenhuma mensagem é gravada na `outbox`

#### Scenario: Várias condições faltando
- **QUANDO** o evento não tem imagem, tem `dataHora` no passado e não tem setor nem lote
- **ENTÃO** a resposta `422` lista as quatro condições

#### Scenario: Implementação provisória da composição
- **QUANDO** o Inventário sobe sem as histórias US-19 e US-20
- **ENTÃO** a publicação de qualquer evento é recusada com `422` por falta de mapa e de lote

### Requirement: Catálogo público só com eventos publicados
O Inventário DEVE (MUST) expor `GET /api/inventario/catalogo/eventos`, sem exigir token, que lista de forma paginada somente os eventos em `PUBLICADO`, ordenados por `dataHora` crescente, com `id`, `nome`, `descricao`, `categoria`, `dataHora`, `local`, `cidade`, `imagemUrl` e `aberturaVendasEm`. Eventos em `RASCUNHO`, `ENCERRADO` e `CANCELADO` DEVEM (MUST) ficar de fora, e o `organizadorUsuarioId` não faz parte da resposta. Busca, filtros e cache ficam com a US-21.

#### Scenario: Só publicados
- **QUANDO** existem eventos em `RASCUNHO`, `PUBLICADO`, `ENCERRADO` e `CANCELADO` e alguém sem token chama o catálogo
- **ENTÃO** a resposta traz apenas o evento `PUBLICADO`

#### Scenario: Evento sai do catálogo ao encerrar
- **QUANDO** o dono encerra um evento `PUBLICADO`
- **ENTÃO** ele deixa de aparecer no catálogo

#### Scenario: Dono não exposto
- **QUANDO** o catálogo lista um evento
- **ENTÃO** a resposta não contém `organizadorUsuarioId`
