# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/mapa-assentos` e `specs/spa-organizador-mapa`. Esta mudança parte da branch da US-18 (ainda não integrada), cujo `EventoService`, `ComposicaoEvento`, `SecurityConfig` e `OutboxRepository` ela usa. O modelo de dados (`docs/modelo-dados-conceitual.md` §5) define `SETOR` (`nome`, `tipo`, `capacidade`), `FILA` (`rotulo`, `ordem`) e `ASSENTO` (`numero`, `estado`, `versao`); `ASSENTO.versao` e as transições `LIVRE → RESERVADO → VENDIDO` são das US-23 a US-25.

## Goals / Non-Goals

**Goals:** cobrir os três critérios da US-19 com testes automatizados; deixar a identidade dos assentos estável para as reservas; tornar a publicação (US-18) dependente do mapa real.

**Non-Goals:** lotes, reservas, mapa público ao vivo, posição gráfica dos assentos.

## Decisions

### D1. Um único `PUT` que define o mapa inteiro

"Gerar por grade" e "importar por JSON" são o mesmo corpo: um setor pode ser descrito por `grade` (atalho) ou por `filas` (explícito), e um arquivo JSON importado é só esse corpo. Uma rota idempotente que substitui o mapa evita um conjunto de rotas de CRUD por setor, fila e assento, e permite validar o mapa como um todo (nomes únicos, limite de assentos) antes de gravar. A SPA monta o corpo pelo editor ou pelo JSON colado.

### D2. Substituição por diferença, preservando a identidade

Setor, fila e assento são identificados por chave natural (nome do setor; rótulo da fila no setor; número do assento na fila). A substituição carrega o mapa atual, calcula o que sai, o que entra e o que permanece, e grava só a diferença em uma transação: os que permanecem mantêm `id` e `estado` (as reservas guardam `assento_id`), os que saem são apagados e os novos entram `LIVRE`. Um setor que muda de tipo é tratado como remoção e inclusão. O cálculo fica no `domain` (`Mapa` e `DiferencaMapa`), sem banco, e é o alvo dos testes unitários.

### D3. Regra da abertura das vendas

`emUso = estado != LIVRE`. Se o evento está `PUBLICADO` ou `agora >= aberturaVendasEm`, qualquer assento `emUso` que saia na diferença causa `AssentoEmUsoException` (→ `409 ASSENTO_EM_USO`, com até 50 rótulos `SETOR/FILA-NUMERO`). A checagem roda na mesma transação que a gravação, com os assentos do evento lidos `FOR UPDATE`, para que uma reserva concorrente (US-23) não escape entre a leitura e a escrita. `ENCERRADO` e `CANCELADO` recusam a substituição (`TransicaoInvalidaException`).

### D4. Geração de rótulos e limites

Rótulos da grade seguem as colunas de planilha: `A` a `Z`, `AA`, `AB`... Os assentos de cada fila são numerados de 1 a n e guardados como texto (`ASSENTO.numero`). Limites (200 filas, 500 assentos por fila, 50000 assentos por evento, pista até 100000) protegem o banco e a SPA; ficam como constantes do `domain`, testadas nas bordas.

### D5. Persistência

`V4__mapa.sql` cria `setor (id, evento_id, nome, tipo, capacidade, ordem)` com `UNIQUE (evento_id, nome)`, `fila (id, setor_id, rotulo, ordem)` com `UNIQUE (setor_id, rotulo)` e `assento (id, fila_id, numero, estado, versao)` com `UNIQUE (fila_id, numero)` e `CHECK` do estado. Chaves estrangeiras com `ON DELETE CASCADE` a partir de `evento`, para a limpeza de testes. As inserções usam `batch` do `JdbcClient`/`JdbcTemplate` (até 50000 linhas por chamada), e a leitura do mapa para a SPA traz só filas e contagens, não os assentos.

### D6. Composição para a publicação

`ComposicaoJdbc` (persistence) substitui `ComposicaoVazia`: lê os setores do evento (`setorId`, `nome`, `tipo`, `capacidade`) e informa `possuiLote = false` até a US-20, que passa a consultar `lote`. Assim a publicação continua recusada com `SEM_LOTE`, e `SEM_MAPA` só aparece quando não há setor.

### D7. SPA

Uma página com a lista de setores em estado local; cada setor é uma linha com tipo, nome e capacidade (pista) ou filas × assentos (grade). A importação de JSON valida só a forma (objeto com `setores`) e deixa o servidor validar o conteúdo. Descritos por `filas` explícitas, os setores importados são mostrados e reenviados sem converter para grade.

## Risks / Trade-offs

- **Substituir um mapa grande é pesado (até 50000 assentos)** → inserções em lote e leitura só do necessário; o limite protege o pior caso, e a operação é rara (Organizador, antes das vendas).
- **Concorrência com reservas** → leitura `FOR UPDATE` dos assentos (D3); quando a US-23 existir, ela deve usar o mesmo bloqueio de linha de `assento`.
- **Identidade por rótulo/número** → renomear uma fila equivale a remover e incluir; aceito, e só falha se houver assentos em uso.

## Migration Plan

`V4` é aditiva. O rollback é reverter o PR e recriar o ambiente (`docker compose down -v`).

## Open Questions

- Pista com capacidade reduzida depois de vendas: depende dos lotes (US-20) e das reservas (US-23); registrado nas duas.
