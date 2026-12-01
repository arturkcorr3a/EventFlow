# mapa-assentos Specification

## Purpose

Define como o Organizador monta o mapa de assentos de um evento (setores de pista e numerados), como o mapa é consultado e substituído, e a garantia de que, depois da abertura das vendas, nenhum assento já reservado ou vendido desaparece.

## Requirements

### Requirement: Definição do mapa do evento
O Inventário DEVE (MUST) aceitar `PUT /api/inventario/organizador/eventos/{id}/mapa`, do Organizador dono, com `{ "setores": [...] }` e substituir o mapa do evento pelo informado, em uma única transação. Cada setor tem `nome` (até 100 caracteres, único no evento) e `tipo`: `PISTA`, com `capacidade` de 1 a 100000; ou `NUMERADO`, descrito por `grade` (`filas` de 1 a 200 e `assentosPorFila` de 1 a 500) ou por `filas`, uma lista de `{ "rotulo", "assentos" }` (1 a 200 filas, `assentos` de 1 a 500, `rotulo` único no setor). O evento DEVE (MUST) ter ao menos um setor, e a soma de assentos dos setores numerados não pode passar de 50000. Mapa inválido DEVE (MUST) ser recusado com `400` e a lista dos problemas, sem alterar nada.

#### Scenario: Setor de pista
- **QUANDO** o dono envia um setor `PISTA` com `capacidade` 500
- **ENTÃO** o Inventário responde `200` com o setor, `capacidade` 500 e nenhuma fila

#### Scenario: Setor numerado por grade
- **QUANDO** o dono envia um setor `NUMERADO` com `grade` de 3 filas por 4 assentos
- **ENTÃO** o setor tem 3 filas com rótulos `A`, `B` e `C`, 4 assentos numerados de 1 a 4 em cada uma e `capacidade` 12

#### Scenario: Setor numerado com filas descritas
- **QUANDO** o dono envia um setor `NUMERADO` com as filas `{rotulo: "VIP1", assentos: 6}` e `{rotulo: "VIP2", assentos: 8}`
- **ENTÃO** o setor tem as duas filas com 6 e 8 assentos e `capacidade` 14

#### Scenario: Mapa importado de um arquivo JSON
- **QUANDO** o dono envia o mesmo corpo lido de um arquivo, com um setor `PISTA` e dois `NUMERADO` (um por grade e um por filas)
- **ENTÃO** os três setores são gravados com as capacidades corretas

#### Scenario: Mapa inválido
- **QUANDO** o corpo traz dois setores com o mesmo nome, ou um `PISTA` com `capacidade` 0, ou uma `grade` de 0 filas
- **ENTÃO** o Inventário responde `400` listando os problemas e o mapa anterior permanece

#### Scenario: Evento sem setor
- **QUANDO** o corpo traz `setores` vazio
- **ENTÃO** o Inventário responde `400`

#### Scenario: Limite de assentos
- **QUANDO** a soma de assentos dos setores numerados passa de 50000
- **ENTÃO** o Inventário responde `400` e não grava nada

### Requirement: Estado dos assentos e identidade
Os assentos criados DEVEM (MUST) nascer `LIVRE`. Ao substituir o mapa, o Inventário DEVE (MUST) tratar como o mesmo setor o de mesmo `nome`, como a mesma fila a de mesmo `rotulo` e como o mesmo assento o de mesmo número na fila, mantendo o `id` e o estado dos que permanecem.

#### Scenario: Assentos novos livres
- **QUANDO** um mapa numerado é definido pela primeira vez
- **ENTÃO** todos os assentos estão `LIVRE`

#### Scenario: Assentos que permanecem mantêm a identidade
- **QUANDO** o mapa é substituído por outro que acrescenta uma fila e mantém os demais assentos
- **ENTÃO** os assentos mantidos têm o mesmo `id` e o mesmo estado de antes

### Requirement: Mapa depois da abertura das vendas
Quando o evento está `PUBLICADO` ou a `aberturaVendasEm` já passou, o Inventário DEVE (MUST) recusar com `409` e o código `ASSENTO_EM_USO` um mapa que deixe de conter um assento `RESERVADO` ou `VENDIDO`, sem alterar nada. Assentos `LIVRE` podem ser removidos. Em evento `RASCUNHO` com abertura das vendas no futuro, o mapa pode ser substituído livremente.

#### Scenario: Remover assento livre depois da abertura
- **QUANDO** o evento está `PUBLICADO` e o novo mapa remove só assentos `LIVRE`
- **ENTÃO** o Inventário responde `200` e os assentos removidos deixam de existir

#### Scenario: Remover assento reservado depois da abertura
- **QUANDO** o evento está `PUBLICADO`, o assento `A-2` está `RESERVADO` e o novo mapa não o contém
- **ENTÃO** o Inventário responde `409` com `ASSENTO_EM_USO` citando `A-2`
- **E** o mapa e o estado dos assentos continuam como estavam

#### Scenario: Remover assento vendido depois da data de abertura
- **QUANDO** a `aberturaVendasEm` já passou, o evento está `RASCUNHO` e um assento `VENDIDO` ficaria fora do novo mapa
- **ENTÃO** o Inventário responde `409` com `ASSENTO_EM_USO`

#### Scenario: Rascunho antes da abertura
- **QUANDO** o evento está `RASCUNHO` com a abertura das vendas no futuro
- **ENTÃO** qualquer mapa válido substitui o anterior

### Requirement: Quem e quando pode alterar o mapa
O Inventário DEVE (MUST) permitir ler e substituir o mapa somente ao Organizador dono do evento (`404` para outro Organizador, igual ao evento inexistente), exigir o papel `ORGANIZADOR` (`401` sem token, `403` sem o papel) e recusar com `409` a substituição quando o evento estiver `ENCERRADO` ou `CANCELADO`. A leitura vale em qualquer estado.

#### Scenario: Outro Organizador
- **QUANDO** um Organizador que não é o dono chama `PUT` ou `GET` do mapa
- **ENTÃO** o Inventário responde `404`

#### Scenario: Evento cancelado
- **QUANDO** o dono tenta substituir o mapa de um evento `CANCELADO`
- **ENTÃO** o Inventário responde `409` e o mapa não muda

### Requirement: Consulta do mapa
O Inventário DEVE (MUST) responder `GET /api/inventario/organizador/eventos/{id}/mapa` com os setores do evento (`id`, `nome`, `tipo`, `capacidade`) e, nos numerados, as filas (`rotulo` e quantidade de assentos), na ordem em que foram definidos.

#### Scenario: Mapa lido
- **QUANDO** o dono consulta um evento com um setor `PISTA` e um `NUMERADO` de 2 filas
- **ENTÃO** a resposta traz os dois setores na ordem definida, o numerado com 2 filas e suas quantidades

#### Scenario: Evento sem mapa
- **QUANDO** o dono consulta um evento que ainda não tem mapa
- **ENTÃO** a resposta é `200` com `setores` vazio

### Requirement: Mapa na regra de publicação
A porta `ComposicaoEvento` DEVE (MUST) informar os setores reais do evento, de modo que a pendência `SEM_MAPA` da publicação deixe de existir quando há ao menos um setor, e o `event.published` DEVE (MUST) levar esses setores em `setores[]` com `setorId`, `nome`, `tipo` e `capacidade`.

#### Scenario: Publicar com mapa e ainda sem lote
- **QUANDO** o dono publica um evento com imagem, data futura e mapa, mas sem lote
- **ENTÃO** o Inventário responde `422` com só a pendência `SEM_LOTE`

#### Scenario: Setores no event.published
- **QUANDO** um evento com um setor `PISTA` e um `NUMERADO` é publicado (com lote simulado no teste)
- **ENTÃO** a linha da `outbox` traz os dois setores com `setorId`, `nome`, `tipo` e `capacidade`
