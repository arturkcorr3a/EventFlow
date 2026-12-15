# Tasks

Os grupos correspondem aos itens do checklist `Tasks` do cartão (US-19.n). Comandos `./mvnw` em `services/inventario/`.

## 1. Domínio do mapa

- [x] 1.1 Criar em `domain` `TipoSetor`, `EstadoAssento`, `DefinicaoSetor` (pista, grade, filas), `Mapa` (expansão em setores, filas e assentos com rótulos de planilha), `DiferencaMapa` e as exceções `MapaInvalidoException` (lista de problemas) e `AssentoEmUsoException`. Verificar com `./mvnw test` e `ArchitectureTest`
- [x] 1.2 Testes unitários: rótulos `A..Z, AA`, expansão de grade e de filas explícitas, capacidades, validações e limites nas bordas, nomes e rótulos duplicados, e a diferença (permanece, entra, sai, troca de tipo) com a regra de assento em uso. Verificar com `./mvnw test` e cobertura de `domain` ≥ 70%

## 2. Persistência

- [x] 2.1 Criar `V4__mapa.sql` (D5), `MapaRepository` (porta) e `persistence/JdbcMapaRepository` (carregar mapa com estados, aplicar diferença em lote, ler resumo) e `ComposicaoJdbc` no lugar de `ComposicaoVazia` (D6). Atualizar `BaseServiceIT` para as migrações 1 a 4. Verificar com IT: tabelas, unicidades e `CHECK`, identidade preservada e remoção de assentos livres

## 3. API

- [x] 3.1 Criar `application/MapaService` (substituir, consultar; dono, estados do evento, regra D3 na transação) com testes unitários (Mockito). Verificar com `./mvnw test`
- [x] 3.2 Criar `api/MapaController` (`PUT` e `GET` em `/organizador/eventos/{id}/mapa`), DTOs e o mapeamento de erros (`400` com `problemas`, `409 ASSENTO_EM_USO`). Verificar com testes `@WebMvcTest`
- [x] 3.3 Criar o IT `MapaApiIT` com os cenários de `mapa-assentos` (pista, grade, filas, JSON, inválido, vazio, limite, identidade, abertura das vendas com assentos `RESERVADO` e `VENDIDO` plantados no banco, dono, `ENCERRADO`, leitura, publicação com só `SEM_LOTE`, `setores[]` no `event.published`). Verificar com `./mvnw verify`

## 4. Telas

- [x] 4.1 Criar `src/api/mapa.ts` e `pages/organizador/MapaPage.tsx` (editor, total calculado, JSON, erros), a rota e o link "Mapa de assentos" na página do evento. Testes Vitest de `spa-organizador-mapa`. Verificar com `npm run lint && npm test && npm run build`

## 5. Documentação e verificação

- [x] 5.1 Atualizar `services/inventario/README.md`, `frontend/README.md` e `docs/arquitetura-c4.md` §5.2. Verificar os links
- [x] 5.2 Rodar `openspec validate us-19-mapa-de-assentos --strict`, `./mvnw -B spotless:check checkstyle:check verify` e as verificações da SPA

## Desvios do plano durante a implementação

- Os testes do domínio ficaram em `MapaTest` (24 casos) e o de serviço em `MapaServiceTest`; a persistência e a API são cobertas por `MapaApiIT` (22 cenários, inclusive o mapa de 50000 assentos e duas substituições simultâneas), sem um `@WebMvcTest` à parte.
- `ApiTestKit` (JWKS, tokens, HTTP e consumo do Kafka) passou a ser compartilhado pelos ITs novos.
- 5.2 inclui as verificações completas do Inventário (95 testes unitários e 58 de integração) e da SPA (76 testes), todas passando.

## Workflow follow-up

- Arquivar a mudança com `/opsx:archive` antes do PR; rebasear sobre `develop` depois do merge da US-18.
- Comentar no cartão da US-20 que a composição passa a consultar `lote` e que o mapa não pode reduzir a capacidade abaixo da soma dos lotes.
