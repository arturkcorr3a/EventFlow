# catalogo-eventos Specification

## Purpose

Define a leitura pública do catálogo de eventos (lista com busca e filtros e página do evento com preços e disponibilidade por setor), servida de cache e invalidada pelas mudanças que a afetam.

## Requirements

### Requirement: Lista com busca e filtros
O Inventário DEVE (MUST) responder `GET /api/inventario/catalogo/eventos`, sem exigir token, com os eventos `PUBLICADO` por `dataHora` crescente, paginados (`page` a partir de 0 e `size` de 1 a 100, padrão 20; valores fora disso resultam em `400`), e DEVE (MUST) aceitar os filtros combináveis `q` (o nome contém o texto, sem diferenciar maiúsculas; os caracteres `%` e `_` valem como texto), `cidade` e `categoria` (iguais, sem diferenciar maiúsculas), `de` e `ate` (instantes ISO 8601: `dataHora` maior ou igual a `de` e menor que `ate`). Cada item DEVE (MUST) trazer `id`, `nome`, `descricao`, `categoria`, `dataHora`, `local`, `cidade`, `imagemUrl` e `aberturaVendasEm`, e nunca o dono do evento.

#### Scenario: Busca por nome
- **QUANDO** existem os eventos "Rock in Rio" e "Festival Jazz" e o filtro é `q=rock`
- **ENTÃO** a resposta traz só "Rock in Rio"

#### Scenario: Filtros combinados
- **QUANDO** o filtro é `cidade=porto alegre`, `categoria=musica` e um intervalo de datas
- **ENTÃO** só os eventos que atendem aos três aparecem

#### Scenario: Caracteres especiais no texto
- **QUANDO** o filtro é `q=100%` e existe um evento "Festa 100% Rock" e outro "Festa 1000"
- **ENTÃO** só o primeiro aparece

#### Scenario: Eventos não publicados
- **QUANDO** existem eventos em `RASCUNHO`, `ENCERRADO` e `CANCELADO`
- **ENTÃO** nenhum aparece, com ou sem filtros

#### Scenario: Paginação
- **QUANDO** existem 25 eventos publicados e a lista é pedida com `size=10&page=2`
- **ENTÃO** a resposta traz 5 itens, `total` 25 e `totalPages` 3

#### Scenario: Parâmetros inválidos
- **QUANDO** `size` é 0 ou 101, `page` é negativo ou `de` não é uma data
- **ENTÃO** o Inventário responde `400`

### Requirement: Página do evento com lotes e disponibilidade
O Inventário DEVE (MUST) responder `GET /api/inventario/catalogo/eventos/{id}`, sem exigir token, para um evento `PUBLICADO`, com os dados públicos do evento e a lista de setores, cada um com `id`, `nome`, `tipo`, `capacidade`, `assentosLivres` (contagem de assentos `LIVRE` nos setores numerados; nulo na pista), `loteVigente` (`id`, `nome`, `preco`, `quantidadeDisponivel`, `inicioVenda`, `fimVenda`, ou nulo quando nenhum lote está em venda, pela regra de lote vigente da US-20) e `disponivel`, verdadeiro quando há lote vigente com ingressos e, no setor numerado, assentos livres. Evento inexistente ou em outro estado DEVE (MUST) responder `404`.

#### Scenario: Setores com preço e disponibilidade
- **QUANDO** um evento publicado tem um setor de pista com lote vigente de 50,00 e 80 ingressos, e um numerado com 10 assentos livres e lote vigente
- **ENTÃO** a resposta traz os dois setores com `loteVigente`, `preco`, `quantidadeDisponivel` e `disponivel` verdadeiro

#### Scenario: Sem lote em venda
- **QUANDO** o lote de um setor está esgotado e o próximo ainda não existe
- **ENTÃO** `loteVigente` é nulo e `disponivel` é falso

#### Scenario: Setor numerado sem assentos livres
- **QUANDO** todos os assentos de um setor numerado estão reservados ou vendidos
- **ENTÃO** `assentosLivres` é 0 e `disponivel` é falso, mesmo com lote vigente

#### Scenario: Evento não publicado
- **QUANDO** o evento está em `RASCUNHO`, `ENCERRADO` ou `CANCELADO`, ou não existe
- **ENTÃO** o Inventário responde `404`

### Requirement: Leituras servidas do cache
O Inventário DEVE (MUST) guardar no Redis o resultado de cada lista (por combinação de filtros e página) e de cada página de evento, com TTL de 60 segundos na lista e de 30 segundos no detalhe, de modo que visitas repetidas dentro desse prazo não consultem o PostgreSQL. Se o Redis estiver indisponível, DEVE (MUST) responder normalmente a partir do banco, sem erro para o cliente.

#### Scenario: Segunda visita vem do cache
- **QUANDO** a lista é pedida duas vezes e, entre as duas chamadas, o nome de um evento é alterado diretamente no banco, fora da aplicação
- **ENTÃO** a segunda resposta ainda traz o nome antigo (veio do cache)

#### Scenario: Filtros diferentes, entradas diferentes
- **QUANDO** duas combinações de filtros diferentes são pedidas
- **ENTÃO** cada uma tem a sua resposta, sem que uma devolva o resultado da outra

#### Scenario: Redis fora do ar
- **QUANDO** o Redis está indisponível e o catálogo é pedido
- **ENTÃO** a resposta é `200` com os dados do banco

### Requirement: Invalidação por mudanças
O Inventário DEVE (MUST) invalidar todas as entradas do catálogo, depois do commit da transação, quando um evento é publicado, encerrado ou cancelado, quando o mapa é redefinido e quando um lote é criado, alterado ou removido, de modo que a leitura seguinte reflita a mudança. Uma transação desfeita NÃO DEVE (MUST NOT) invalidar o cache.

#### Scenario: Evento publicado aparece na lista
- **QUANDO** a lista foi lida (e guardada) antes de um evento ser publicado e o evento é publicado
- **ENTÃO** a leitura seguinte já o inclui

#### Scenario: Evento encerrado sai da lista
- **QUANDO** um evento publicado é encerrado ou cancelado
- **ENTÃO** a leitura seguinte da lista e do detalhe já não o mostra (`404` no detalhe)

#### Scenario: Mudança de lote
- **QUANDO** o detalhe foi lido e o dono remove o lote vigente e cria outro de preço diferente
- **ENTÃO** a leitura seguinte do detalhe mostra o novo preço

#### Scenario: Mapa redefinido
- **QUANDO** o dono redefine o mapa de um evento publicado
- **ENTÃO** a leitura seguinte do detalhe mostra a nova capacidade

#### Scenario: Transação desfeita
- **QUANDO** uma operação falha e a transação é desfeita
- **ENTÃO** a versão do catálogo não muda
