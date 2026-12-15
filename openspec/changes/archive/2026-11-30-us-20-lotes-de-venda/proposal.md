# Proposal

## Why

A US-20 ([cartão no Trello](https://trello.com/c/tHZQvsc8)) pede que o Organizador crie lotes com preço, quantidade e período, para escalonar os preços das vendas. Os lotes completam a regra de publicação da US-18 (hoje `SEM_LOTE` sempre bloqueia) e definem o preço e a disponibilidade que o catálogo (US-21) mostra e que a reserva (US-23) decrementa.

Critérios de aceitação da história:

1. Cada lote tem setor, preço, quantidade, início e fim de venda.
2. Quando um lote esgota ou vence, o próximo lote do setor entra em venda automaticamente.
3. A soma das quantidades dos lotes não pode passar a capacidade do setor.

## What Changes

- **Inventário:** tabela `lote` (migração `V5`), conforme `docs/modelo-dados-conceitual.md` §5 (`ordem`, `preco`, `quantidade`, `quantidade_disponivel`, `inicio_venda`, `fim_venda`), e as rotas do Organizador `POST`, `GET`, `PUT` e `DELETE` em `/api/inventario/organizador/eventos/{id}/lotes`.
- **Regras de lote, em Java puro no `domain`:** período válido (início antes do fim), preço e quantidade válidos, lotes de um mesmo setor sem sobreposição de períodos, soma das quantidades dentro da capacidade do setor, e a função `LoteVigente` que decide qual lote do setor está em venda.
- **Virada automática:** não há tarefa agendada; o lote vigente é calculado a cada leitura a partir do relógio e da disponibilidade (ver `design.md`, D2). Assim a virada vale mesmo com o serviço reiniciado e é a mesma regra que a reserva (US-23) e o catálogo (US-21) vão usar.
- **Edição e remoção:** só de lote sem nenhuma reserva ou venda (`quantidade_disponivel = quantidade`).
- **Integração com o mapa (US-19):** o mapa não pode reduzir a capacidade de um setor abaixo da soma dos seus lotes nem remover um setor que tenha lotes (`409`).
- **Publicação:** a porta `ComposicaoEvento` passa a informar `possuiLote` de verdade; com isso a publicação (US-18) fica possível ponta a ponta, e `SEM_LOTE` some quando há ao menos um lote.
- **SPA:** página "Lotes de venda" do evento (listar com situação, criar e remover).
- **Documentos:** `docs/arquitetura-c4.md` (§5.2), `services/inventario/README.md`, `frontend/README.md`.

Fora do escopo: decremento de `quantidade_disponivel` por reservas e vendas (US-23 a US-25); exibição pública de preços e disponibilidade (US-21); reabertura de lote esgotado por devolução de reserva (acontece naturalmente quando a US-23/24 repuserem a quantidade, porque o lote vigente é recalculado a cada leitura).

## Capabilities

### New Capabilities

- `lotes-venda`: criação, consulta, alteração e remoção de lotes, regras de período e de capacidade e o cálculo do lote vigente por setor.
- `spa-organizador-lotes`: tela do Organizador para gerir os lotes de um evento.

### Modified Capabilities

Nenhuma capability consolidada muda de texto. Dois requisitos de mudanças ainda não arquivadas passam a ser atendidos ou estendidos aqui, por requisitos próprios: a pendência `SEM_LOTE` da publicação (US-18, `eventos`) e a substituição do mapa (US-19, `mapa-assentos`), que ganha as recusas por lotes.

## Impact

- **Inventário:** migração `V5__lote.sql`; código em `domain`, `application`, `persistence` e `api`; `MapaService` ganha a checagem dos lotes; `ComposicaoJdbc` consulta `lote`.
- **API:** rotas novas sob `/api/inventario/organizador/eventos/{id}/lotes`.
- **SPA:** nova página e rota `/organizador/eventos/:eventoId/lotes`, link na página do evento.
- **Outras histórias:** a US-21 usa `LoteVigente` para mostrar preço e disponibilidade; a US-23 decrementa `quantidade_disponivel` e deve respeitar o mesmo cálculo de lote vigente.
- **Dependência de branch:** parte da branch da US-19 (que parte da US-18), ainda não integradas em `develop`.
