# Proposal

## Why

A US-19 ([cartão no Trello](https://trello.com/c/LRSGZyBE)) pede que o Organizador defina setores, filas e assentos do local, para vender lugares marcados. É o que torna possível publicar um evento (critério 3 da US-18: "ao menos um mapa") e a base da reserva atômica de assentos (US-23) e do mapa ao vivo (US-22). Hoje o Inventário não tem `setor`, `fila` nem `assento`, e a porta `ComposicaoEvento` da US-18 devolve sempre "sem mapa".

Critérios de aceitação da história:

1. O mapa tem setores; cada setor é numerado (filas e assentos) ou de pista (só capacidade).
2. O mapa pode ser gerado por grade (nº de filas × assentos) e importado por JSON.
3. Após a abertura das vendas, o mapa não pode remover assentos já reservados ou vendidos.

## What Changes

- **Inventário:** tabelas `setor`, `fila` e `assento` (migração `V4`), conforme `docs/modelo-dados-conceitual.md` §5, e a rota única `PUT /api/inventario/organizador/eventos/{id}/mapa`, que **define o mapa inteiro** do evento. O corpo aceita as três formas de setor: pista (só capacidade), numerado por grade (filas × assentos por fila) e numerado com filas descritas uma a uma. É o mesmo corpo para "gerar por grade" e "importar por JSON". `GET` na mesma rota devolve o mapa.
- **Regra de abertura das vendas:** quando o evento está `PUBLICADO` ou a data de abertura das vendas já passou, um assento que não está `LIVRE` (reservado ou vendido) não pode deixar de existir no novo mapa; a resposta é `409` e nada é alterado. Os assentos que permanecem mantêm o `id` e o estado.
- **Publicação:** a porta `ComposicaoEvento` passa a ler os setores de verdade (`ComposicaoJdbc` substitui `ComposicaoVazia`), de modo que `SEM_MAPA` some quando há setor, e o `setores[]` do `event.published` sai preenchido. `SEM_LOTE` continua valendo até a US-20.
- **SPA:** página "Mapa de assentos" do evento, com editor de setores (pista, grade) e importação de JSON.
- **Documentos:** `docs/arquitetura-c4.md` (§5.2), `services/inventario/README.md`, `frontend/README.md`.

Fora do escopo: lotes (US-20); consulta pública e ao vivo do mapa (US-22); reservar e vender assentos (US-23 a US-25, que mudam o estado do assento); desenho gráfico do mapa (posição x/y dos assentos); capacidade de pista abaixo do que foi vendido (depende dos lotes, US-20, e das reservas).

## Capabilities

### New Capabilities

- `mapa-assentos`: definição, consulta e substituição do mapa de assentos de um evento, com as regras de abertura das vendas.
- `spa-organizador-mapa`: tela do Organizador para montar o mapa por grade ou JSON.

### Modified Capabilities

Nenhuma capability já consolidada em `openspec/specs/` muda de texto. O requisito "Regra de publicação" da mudança da US-18 (`eventos`, ainda não arquivada) passa a ser atendido na parte do mapa por esta história.

## Impact

- **Inventário:** migração `V4__mapa.sql`; código nas camadas `domain` (mapa e validações), `application`, `persistence` e `api`; `ComposicaoVazia` é substituída.
- **API:** rotas novas sob `/api/inventario/organizador/eventos/{id}/mapa`.
- **SPA:** nova página e rota `/organizador/eventos/:eventoId/mapa`, link na página do evento.
- **Outras histórias:** a US-20 passa a checar `SETOR.capacidade` ao criar lotes e vai recusar mapa que reduza a capacidade abaixo da soma dos lotes; a US-22 e a US-23 usam `assento.estado` e `assento.versao`; a US-21 mostra os setores na página do evento.
- **Dependência de branch:** parte da branch da US-18 (ainda não integrada em `develop`), porque usa `EventoService`, `ComposicaoEvento` e a segurança do Inventário introduzidos lá.
