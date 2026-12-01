# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/lotes-venda` e `specs/spa-organizador-lotes`. Parte da branch da US-19 (mapa), cujo `setor.capacidade` limita a soma dos lotes. O modelo de dados (§5) define `LOTE` com `ordem` ("sequência de entrada em venda"), `preco`, `quantidade`, `quantidade_disponivel`, `inicio_venda` e `fim_venda`.

## Goals / Non-Goals

**Goals:** cobrir os três critérios da US-20 com testes; tornar a publicação (US-18) possível ponta a ponta; fixar a regra do lote vigente num só lugar para o catálogo (US-21) e a reserva (US-23).

**Non-Goals:** reservar e vender (decrementar `quantidade_disponivel`); exibir lotes ao público.

## Decisions

### D1. Regras no domínio, sem Spring

`Lote` (campos e invariantes), `DadosLote` (entrada), `RegrasDeLote.validar(...)` (campos, sobreposição, capacidade) e `LoteVigente.de(...)` são Java puro, com testes unitários exaustivos (item US-20.3 do cartão). A camada de aplicação só carrega os dados, chama as regras e grava.

### D2. Virada automática por cálculo, não por tarefa

O critério "o próximo lote entra em venda automaticamente" não exige um *job*: o lote vigente é uma função do relógio e da disponibilidade, calculada em cada leitura (`LoteVigente.de(lotesDoSetor, agora)`). Vantagens: vale com reinício do serviço, não tem janela entre o esgotar e a virada, e quando uma reserva expirada devolve ingressos (US-24) o lote volta a ser vigente sem nada a fazer. A regra, percorrendo os lotes por `inicioVenda`: esgotado é pulado e marca "anterior esgotado"; vencido é pulado e zera essa marca; o primeiro restante é vigente se o período começou ou se o anterior se esgotou; senão não há lote em venda (por exemplo, lote anterior só venceu e o seguinte começa depois).

*Interpretação registrada:* "quando um lote esgota ou vence, o próximo entra em venda" é lida como "o próximo entra quando o anterior esgota (mesmo antes da data de início dele) ou quando chega a data de início dele (que, em lotes contíguos, é o instante em que o anterior vence)". Se o organizador deixa uma folga entre dois lotes, a folga é um período sem venda. Alternativa descartada: ignorar `inicioVenda` dos lotes depois do primeiro, o que tornaria o campo sem efeito.

### D3. Consistência por trava de linha

Criar, alterar e remover lotes de um setor trava a linha do setor (`SELECT ... FOR UPDATE`) na transação, lê os lotes do setor e valida a soma e a sobreposição contra o que está gravado. Duas criações simultâneas no mesmo setor se serializam, então a soma nunca passa da capacidade. Não há restrição de exclusão no banco (exigiria `btree_gist`); a trava e os testes de concorrência bastam.

### D4. `ordem`

`ordem` (sequência de entrada em venda) é recalculada por setor após cada mudança, pelo rank de `inicio_venda`, e serve à leitura e à ordenação; as regras usam `inicio_venda`, não `ordem`.

### D5. Mapa e lotes

`MapaService.definir` (US-19) passa a consultar a soma dos lotes por setor (`LoteRepository.somaPorSetor`) e recusa o mapa que remove ou muda o tipo de um setor com lotes (`SETOR_COM_LOTES`) ou deixa a capacidade abaixo da soma (`CAPACIDADE_ABAIXO_DOS_LOTES`). A chave estrangeira `lote → setor` é `ON DELETE CASCADE` só para a limpeza do evento inteiro; a proteção contra perder lotes é a checagem do serviço, dentro da mesma transação que trava o evento.

### D6. Dinheiro

`preco` é `numeric(10,2)` no banco e `BigDecimal` no código, nunca `double`. A API recebe e devolve número JSON; a SPA formata em reais (`Intl.NumberFormat('pt-BR')`) e envia o valor como número com no máximo duas casas.

### D7. SPA

Página com a lista (situação traduzida: Em venda, Aguardando, Esgotado, Encerrado), formulário de criação e remoção com confirmação. Editar fica pela API (e por remover e recriar enquanto não há vendas), para manter a tela pequena.

## Risks / Trade-offs

- **Lote vigente calculado a cada leitura** → é uma consulta pequena por setor; a US-21 vai servi-lo de cache e invalidar por eventos.
- **Folga entre lotes** → permitida e documentada; a SPA mostra a situação "Aguardando".
- **Relógio do serviço** → o `Clock` injetado já é UTC e testável.

## Migration Plan

`V5` é aditiva. Rollback: reverter o PR e recriar o ambiente.

## Open Questions

- Preço zero (ingresso gratuito): permitido por ora (`preco >= 0`); confirmar com o grupo se o produto deve aceitar.
