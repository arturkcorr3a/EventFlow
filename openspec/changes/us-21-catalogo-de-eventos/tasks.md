# Tasks

Grupos 1 a 4 correspondem aos itens do cartão (US-21.1 a US-21.4). Comandos `./mvnw` em `services/inventario/`.

## 1. Leitura do catálogo (US-21.1, US-21.3)

- [x] 1.1 Adicionar `spring-boot-starter-data-redis` e a configuração (`REDIS_HOST`, `REDIS_PORT` obrigatórias, `REDIS_PASSWORD` opcional, `management.health.redis.enabled=false`); atualizar `RequiredEnvironmentVariables`, `.env.example`, `BaseServiceIT` e os helpers de IT. Verificar com `./mvnw -B compile`
- [x] 1.2 Criar `application/CatalogoService`, `CatalogoRepository`, `CatalogoCache`, `CatalogoInvalidador` e os registros de leitura; `persistence/JdbcCatalogoRepository` (filtros, escape, paginação, detalhe); testes unitários do `CatalogoService` (lote vigente por setor, `disponivel`, chaves de cache por filtro, degradação com cache falho)
- [x] 1.3 `api/CatalogoController` (lista com filtros e validação, detalhe), substituindo a listagem da US-18; manter o JSON existente (`itens`, `total`, `page`, `size`, `totalPages`)

## 2. Cache e invalidação (US-21.2)

- [x] 2.1 `persistence/RedisCatalogoCache` (versão, TTL, `try/catch`) e `RedisCatalogoInvalidador` com `afterCommit`; chamar o invalidador em `EventoService`, `MapaService` e `LoteService`
- [x] 2.2 `CatalogoApiIT` com PostgreSQL, Kafka e Redis reais: todos os cenários de `catalogo-eventos`, inclusive "segunda visita vem do cache" (alteração direta no banco), invalidação por publicar, encerrar, lote e mapa, transação desfeita sem invalidar e Redis parado e religado. Verificar com `./mvnw verify`

## 3. Telas (US-21.4)

- [x] 3.1 `src/api/catalogo.ts`, `CatalogoPage` e `EventoPage` reais (públicas); ajustar `routes.test.tsx` e testes Vitest de `spa-catalogo`. Verificar com `npm run lint && npm test && npm run build`

## 4. Documentação e verificação

- [x] 4.1 Atualizar `services/inventario/README.md`, `frontend/README.md` e `docs/arquitetura-c4.md` §5.2
- [x] 4.2 `openspec validate us-21-catalogo-de-eventos --strict` e verificações completas do Inventário e da SPA

## Desvios do plano durante a implementação

- Cobertura: `CatalogoServiceTest` (7) e `CatalogoApiIT` (16, com Redis real; a queda do Redis é simulada pausando o contêiner). Inventário com 141 testes unitários e 95 de integração; SPA com 95 testes.
- A listagem pública mínima da US-18 (`EventoService.listarPublicados`) foi removida em favor do `CatalogoService`; o JSON da lista não mudou.

## Workflow follow-up

- Arquivar a mudança antes do PR; rebasear sobre `develop` depois do merge das US-18 a US-20.
- Comentar nos cartões das US-23 a US-25 e US-32 que devem chamar `CatalogoInvalidador` ao mudar a disponibilidade.
