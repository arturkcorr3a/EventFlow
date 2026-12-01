# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/catalogo-eventos` e `specs/spa-catalogo`. Parte da branch da US-20 (lotes e `LoteVigente`). O compose já passa `REDIS_HOST`, `REDIS_PORT` e `REDIS_PASSWORD` ao Inventário (variáveis reservadas até agora) e o C4 prevê o cache em `inventario:catalogo:*`. O catálogo público mínimo da US-18 (`EventoService.listarPublicados`) é substituído.

## Goals / Non-Goals

**Goals:** cobrir os três critérios da US-21 com testes; manter o catálogo no ar com o Redis fora; deixar um único ponto de invalidação para as histórias de reserva.

**Non-Goals:** invalidação por reservas, busca por texto completo, ordenações extras.

## Decisions

### D1. CQRS simples sem tabela de leitura separada

O item US-21.1 do cartão pede um "modelo de leitura (CQRS simples) atualizado por eventos". Decisão: o lado de leitura é um conjunto próprio de classes (`CatalogoService`, `CatalogoRepository`, registros `EventoNoCatalogo`, `SetorNoCatalogo`, `LoteNoCatalogo`), separado do modelo de escrita (`Evento`, `Lote`, `Mapa`), mais o cache no Redis, que é o que de fato absorve a leitura. Não se cria uma tabela desnormalizada: as consultas são por índice (`evento_publicado_idx`, `setor_evento_idx`, `lote_setor_idx`), o catálogo cabe em memória do Redis e uma tabela extra exigiria manter duas fontes em sincronia dentro da mesma transação, sem ganho enquanto o cache existe. "Atualizado por eventos" é a invalidação (D3). Se o catálogo crescer a ponto de a consulta de preenchimento do cache pesar, a tabela de leitura entra sem mudar a API.

### D2. Cache: chaves, TTL e versão

Chaves `inventario:catalogo:v<versão>:lista:<hash dos filtros>` e `inventario:catalogo:v<versão>:evento:<id>`, valor em JSON. A **versão** é um contador no Redis (`inventario:catalogo:versao`) lido a cada requisição (uma chamada barata) e incrementado para invalidar tudo de uma vez, em O(1), sem varrer chaves; as entradas antigas expiram pelo TTL. TTL de 60 s na lista e de 30 s no detalhe, que dá o teto de defasagem da disponibilidade enquanto as reservas não invalidam. O hash dos filtros é um UUID de nome (SHA-1) sobre a forma canônica `q|cidade|categoria|de|ate|page|size`, com texto em minúsculas e espaços aparados.

*Alternativa descartada:* apagar por padrão (`SCAN` e `DEL`). Custa proporcional ao número de chaves, justamente na abertura das vendas.

### D3. Invalidação depois do commit

Uma porta `CatalogoInvalidador` (application) é chamada pelos serviços que mudam o catálogo: `EventoService` (publicar, encerrar, cancelar), `MapaService.definir` e `LoteService` (criar, alterar, remover). A implementação no Redis registra um `TransactionSynchronization.afterCommit` quando há transação (e incrementa na hora quando não há), então uma transação desfeita não invalida e uma leitura concorrente não repovoa o cache com dado velho antes do commit. As histórias de reserva chamarão a mesma porta.

### D4. Redis é opcional para responder

Toda leitura do cache e toda escrita nele ficam dentro de `try/catch`: falha de Redis vira um *miss* e a resposta sai do banco, com um aviso no log. `management.health.redis.enabled=false` mantém o Redis fora do `/actuator/health`, para que o contêiner do Inventário não seja considerado doente por causa de um cache. A versão não lida (Redis fora) vale 0 e nenhuma escrita é tentada.

### D5. Consultas

Lista: uma consulta com filtros dinâmicos montados com parâmetros nomeados (nunca concatenando valores), `ILIKE` com escape de `%`, `_` e `\` para o texto, e `LIMIT`/`OFFSET` mais um `count`. Detalhe: três consultas (evento, setores com contagem de assentos livres por `count(*) FILTER (WHERE estado = 'LIVRE')`, lotes do evento), e o lote vigente de cada setor sai de `LoteVigente.de` (a mesma regra da US-20), no `CatalogoService`, com o `Clock` injetado.

### D6. SPA

`CatalogoPage` com formulário de busca e filtros (aplicar com um botão, não a cada tecla, para não gerar uma chamada por caractere) e paginação; `EventoPage` com os setores. As duas são públicas e não enviam `Authorization`.

## Risks / Trade-offs

- **Defasagem de até 30 s na disponibilidade** até as reservas invalidarem o cache → aceita e documentada; a reserva (US-23) é sempre confirmada no banco, então a defasagem nunca causa sobre-venda.
- **Tempestade de cache (*stampede*) quando a versão muda na abertura das vendas** → muitas requisições idênticas vão ao banco ao mesmo tempo; mitigado pelo TTL e pelo índice, e anotado para a US-49 (teste de carga). Um *single-flight* por chave fica como melhoria.
- **Redis fora do ar** → degrada para o banco (D4).

## Migration Plan

Sem migração de banco. O Compose já tem o Redis.

## Open Questions

- Preço "a partir de" na lista: fora desta história; depende de decisão de produto sobre qual lote exibir quando há vários setores.
