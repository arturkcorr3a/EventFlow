# Tasks

Grupos 1 a 4 correspondem aos itens do cartão (US-20.1 a US-20.4). Comandos `./mvnw` em `services/inventario/`.

## 1. Entidade Lote e regras (US-20.1, US-20.3)

- [ ] 1.1 Criar em `domain` `Lote`, `DadosLote`, `SituacaoLote`, `RegrasDeLote`, `LoteVigente`, `LoteInvalidoException` e `ConflitoDeLoteException` (com os códigos `CAPACIDADE_EXCEDIDA`, `PERIODO_SOBREPOSTO`, `LOTE_COM_VENDAS`, `SETOR_COM_LOTES`, `CAPACIDADE_ABAIXO_DOS_LOTES`). Verificar com `./mvnw test` e `ArchitectureTest`
- [ ] 1.2 Testes unitários: validação de campos (preço, casas decimais, quantidade, período), sobreposição (contíguo, dentro, envolvendo, mesmo setor ou outro), capacidade (limites exatos, alteração do próprio lote) e `LoteVigente` em todos os cenários da spec e nas bordas (instantes exatos, esgotado e vencido, sem lotes). Cobertura de `domain` ≥ 70%

## 2. Persistência e API (US-20.2)

- [ ] 2.1 `V5__lote.sql`, `LoteRepository` e `persistence/JdbcLoteRepository` (inserir, atualizar, remover, buscar, listar do evento, lotes do setor com trava do setor, soma por setor, reordenar); `ComposicaoJdbc` com `possuiLote`. Atualizar `BaseServiceIT` para as migrações 1 a 5
- [ ] 2.2 `application/LoteService` (criar, alterar, remover, listar com situação) e a checagem de lotes em `MapaService` (D5), com testes unitários (Mockito) e a atualização de `MapaServiceTest`
- [ ] 2.3 `api/LoteController`, DTOs e mapeamento de erros (`400 LOTE_INVALIDO`, `409` com o código do conflito). Verificar com `./mvnw test`
- [ ] 2.4 `LoteApiIT` com os cenários de `lotes-venda`, inclusive criações simultâneas no mesmo setor (soma nunca excede), virada por esgotar (planta `quantidade_disponivel` 0 no banco), mapa que respeita lotes e a publicação ponta a ponta com a mensagem `event.published` no Kafka. Verificar com `./mvnw verify`

## 3. Telas (US-20.4)

- [ ] 3.1 `src/api/lotes.ts`, `pages/organizador/LotesPage.tsx`, rota e link "Lotes de venda" na página do evento; testes Vitest de `spa-organizador-lotes`. Verificar com `npm run lint && npm test && npm run build`

## 4. Documentação e verificação

- [ ] 4.1 Atualizar `services/inventario/README.md`, `frontend/README.md` e `docs/arquitetura-c4.md` §5.2; e o texto das publicações (`SEM_LOTE` deixa de ser permanente) nos READMEs
- [ ] 4.2 `openspec validate us-20-lotes-de-venda --strict`, verificações completas do Inventário e da SPA

## Workflow follow-up

- Arquivar a mudança antes do PR; rebasear sobre `develop` depois do merge das US-18 e US-19.
