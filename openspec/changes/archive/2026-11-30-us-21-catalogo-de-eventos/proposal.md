# Proposal

## Why

A US-21 ([cartão no Trello](https://trello.com/c/XhCI4PGl)) pede que o Cliente navegue, busque e filtre eventos rapidamente, mesmo na abertura das vendas. É a porta de entrada da jornada de compra e o ponto mais lido do sistema durante o *flash crowd*: na abertura, quase todo o tráfego é leitura de catálogo, e ela não pode derrubar o PostgreSQL que protege contra sobre-venda. Hoje existe só uma listagem mínima dos eventos publicados (US-18), sem busca, filtros, página do evento nem cache.

Critérios de aceitação da história:

1. Lista paginada com busca por nome e filtros por data, cidade e categoria.
2. A página do evento mostra lotes vigentes, preços e disponibilidade por setor.
3. As leituras vêm de cache (Redis) com invalidação por eventos; o banco não recebe uma consulta por visita.

## What Changes

- **Inventário, leitura do catálogo:** `GET /api/inventario/catalogo/eventos` ganha `q` (nome contém), `cidade`, `categoria` (igualdade sem diferenciar maiúsculas), `de` e `ate` (intervalo de `dataHora`) e a paginação existente; novo `GET /api/inventario/catalogo/eventos/{id}` com o evento, e por setor: capacidade, assentos livres (setor numerado), o **lote vigente** (nome, preço e quantidade disponível) e se há venda disponível. Só eventos `PUBLICADO`; os demais respondem `404`.
- **Cache no Redis:** as duas leituras são servidas do Redis (chaves `inventario:catalogo:*`, TTL de 60 s na lista e 30 s no detalhe), com uma **versão** do catálogo que, ao ser incrementada, invalida tudo de uma vez. A versão é incrementada **depois do commit** de toda mudança que afeta o catálogo: publicar, encerrar ou cancelar evento, redefinir o mapa e criar, alterar ou remover lote. Se o Redis estiver fora do ar, o catálogo responde direto do banco.
- **Modelo de leitura separado (CQRS simples):** `CatalogoService` e `CatalogoRepository` próprios, com registros de leitura diferentes das entidades de escrita; o cache é o lado de leitura. Não há tabela de leitura separada (ver `design.md`, D1).
- **SPA:** o catálogo (`/`) passa a listar, buscar e filtrar, e a página do evento (`/eventos/:eventoId`) mostra os setores com preço e disponibilidade.
- **Documentos:** `docs/arquitetura-c4.md` (§5.2), `services/inventario/README.md`, `frontend/README.md`.

Fora do escopo: reservar ou comprar a partir da página do evento (E4 e E5); mapa de assentos ao vivo (US-22); invalidação por reservas, expirações e vendas (acontece quando as US-23 a US-25 e US-32 passarem a chamar o mesmo ponto de invalidação, e até lá a disponibilidade tem a defasagem do TTL); ordenações além da data; busca por texto completo.

## Capabilities

### New Capabilities

- `catalogo-eventos`: leitura pública do catálogo (lista com busca e filtros, detalhe com preços e disponibilidade), cache e invalidação.
- `spa-catalogo`: telas públicas do catálogo e do detalhe do evento.

### Modified Capabilities

Nenhuma capability consolidada muda de texto. O requisito "Catálogo público só com eventos publicados" da mudança da US-18 (`eventos`, não arquivada) é estendido aqui, por requisitos próprios; e `spa-base` (rotas `/` e `/eventos/:eventoId`, ainda provisórias) tem as duas páginas substituídas, o que ajusta o teste de rotas existente.

## Impact

- **Inventário:** dependência `spring-boot-starter-data-redis`; variáveis `REDIS_HOST` e `REDIS_PORT` obrigatórias (o compose já as passa; `REDIS_PASSWORD` opcional); saúde do Redis fora do `/actuator/health` (o catálogo degrada, não cai); `CatalogoService`, `CatalogoRepository`, portas de cache e de invalidação, e chamadas de invalidação nos serviços de evento, mapa e lote.
- **API:** rotas públicas novas sob `/api/inventario/catalogo/**` (a listagem existente ganha parâmetros).
- **SPA:** `CatalogoPage` e `EventoPage` reais, substituindo os marcadores; `routes.test.tsx` ajustado.
- **Outras histórias:** as US-23 a US-25 e US-32 devem chamar `CatalogoInvalidador` ao mudar disponibilidade; a US-22 reaproveita o detalhe por setor.
- **Dependência de branch:** parte da branch da US-20.
