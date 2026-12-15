# lotes-venda Specification

## Purpose

Define os lotes de venda de um setor (preço, quantidade e período), as regras que os mantêm consistentes com a capacidade do setor e entre si, e como se decide qual lote está em venda.

## Requirements

### Requirement: Criação de lote
O Inventário DEVE (MUST) aceitar `POST /api/inventario/organizador/eventos/{id}/lotes`, do Organizador dono, com `setorId` (de um setor do evento), `nome` (até 100 caracteres), `preco` (decimal de 0 a 99999999,99 com no máximo duas casas), `quantidade` (inteiro de 1 a 1000000), `inicioVenda` e `fimVenda`, e responder `201` com o lote, que nasce com `quantidadeDisponivel` igual a `quantidade`. Campo ausente ou inválido, `inicioVenda` que não é anterior a `fimVenda` ou `setorId` que não pertence ao evento DEVEM (MUST) ser recusados com `400` e a lista de `problemas`, sem gravar nada.

#### Scenario: Lote criado
- **QUANDO** o dono cria um lote de 100 ingressos a 50,00 para um setor do evento
- **ENTÃO** o Inventário responde `201` com `quantidadeDisponivel` 100

#### Scenario: Período invertido
- **QUANDO** `inicioVenda` é igual ou posterior a `fimVenda`
- **ENTÃO** o Inventário responde `400` e não grava o lote

#### Scenario: Setor de outro evento
- **QUANDO** o `setorId` é de um setor de outro evento
- **ENTÃO** o Inventário responde `400` e não grava o lote

#### Scenario: Preço com três casas
- **QUANDO** o `preco` é 10,999
- **ENTÃO** o Inventário responde `400`

### Requirement: Capacidade do setor
A soma das `quantidade` dos lotes de um setor NÃO DEVE (MUST NOT) passar a `capacidade` do setor. Um lote que a faria passar DEVE (MUST) ser recusado com `409` e o código `CAPACIDADE_EXCEDIDA`, sem gravar nada.

#### Scenario: Soma dentro da capacidade
- **QUANDO** um setor de capacidade 500 recebe lotes de 200 e de 300
- **ENTÃO** os dois são criados

#### Scenario: Soma acima da capacidade
- **QUANDO** um setor de capacidade 500 já tem lotes somando 400 e o dono cria outro de 101
- **ENTÃO** o Inventário responde `409` com `CAPACIDADE_EXCEDIDA` e o lote não é criado

### Requirement: Períodos sem sobreposição
Os períodos de venda dos lotes de um mesmo setor NÃO DEVEM (MUST NOT) se sobrepor, sendo permitido que um comece exatamente quando o anterior termina. A sobreposição DEVE (MUST) ser recusada com `409` e o código `PERIODO_SOBREPOSTO`.

#### Scenario: Lotes em sequência
- **QUANDO** o segundo lote começa no instante em que o primeiro termina
- **ENTÃO** os dois são aceitos

#### Scenario: Lotes sobrepostos
- **QUANDO** o segundo lote começa antes do fim do primeiro
- **ENTÃO** o Inventário responde `409` com `PERIODO_SOBREPOSTO`

#### Scenario: Setores diferentes
- **QUANDO** dois lotes de setores diferentes têm o mesmo período
- **ENTÃO** os dois são aceitos

### Requirement: Lote vigente e virada automática
O lote vigente de um setor DEVE (MUST) ser calculado, a cada leitura, a partir do relógio e da disponibilidade, percorrendo os lotes por `inicioVenda`: um lote esgotado (`quantidadeDisponivel` 0) é pulado e libera o seguinte; um lote vencido (`fimVenda` já passou) é pulado; o primeiro lote restante é o vigente se o seu período já começou ou se o lote anterior se esgotou. Se o próximo lote ainda não começou e o anterior apenas venceu, nenhum lote está em venda até o início dele. Não DEVE (MUST NOT) depender de tarefa agendada nem de estado em memória.

#### Scenario: Primeiro lote em venda
- **QUANDO** o primeiro lote já começou e ainda tem ingressos
- **ENTÃO** ele é o vigente

#### Scenario: Lote esgotado libera o próximo antes do início dele
- **QUANDO** o primeiro lote se esgota e o segundo só começaria em 2 dias
- **ENTÃO** o segundo é o vigente

#### Scenario: Lote vencido, próximo já começou
- **QUANDO** o primeiro lote venceu e o segundo começou
- **ENTÃO** o segundo é o vigente

#### Scenario: Lote vencido, próximo ainda não começou
- **QUANDO** o primeiro lote venceu e o segundo só começa daqui a 1 hora
- **ENTÃO** nenhum lote está em venda

#### Scenario: Todos esgotados ou vencidos
- **QUANDO** todos os lotes do setor estão esgotados ou vencidos
- **ENTÃO** nenhum lote está em venda

#### Scenario: Sobrevive a reinício
- **QUANDO** o serviço é reiniciado entre o esgotar do primeiro lote e a consulta
- **ENTÃO** a consulta devolve o segundo como vigente

### Requirement: Consulta dos lotes
O Inventário DEVE (MUST) responder `GET /api/inventario/organizador/eventos/{id}/lotes` ao dono, em qualquer estado do evento, com os lotes de todos os setores (`id`, `setorId`, `setorNome`, `nome`, `ordem`, `preco`, `quantidade`, `quantidadeDisponivel`, `inicioVenda`, `fimVenda`) ordenados por setor e início, e a `situacao` de cada um: `VIGENTE`, `AGUARDANDO`, `ESGOTADO` ou `ENCERRADO` (vencido sem esgotar).

#### Scenario: Situações
- **QUANDO** um setor tem um lote esgotado, um vigente e um futuro
- **ENTÃO** a resposta os mostra como `ESGOTADO`, `VIGENTE` e `AGUARDANDO`

### Requirement: Alteração e remoção só sem vendas
O Inventário DEVE (MUST) permitir `PUT` e `DELETE` em `.../lotes/{loteId}` somente do dono e somente enquanto o lote não teve reserva nem venda (`quantidadeDisponivel` igual a `quantidade`); caso contrário a resposta DEVE (MUST) ser `409` com `LOTE_COM_VENDAS`. A alteração DEVE (MUST) aplicar as mesmas validações da criação, desconsiderando o próprio lote na soma e na sobreposição. `ENCERRADO` e `CANCELADO` recusam criar, alterar e remover (`409`).

#### Scenario: Remoção de lote sem vendas
- **QUANDO** o dono remove um lote sem reservas
- **ENTÃO** o Inventário responde `204` e o lote deixa de existir

#### Scenario: Lote com ingresso reservado
- **QUANDO** um lote tem `quantidadeDisponivel` menor que `quantidade` e o dono tenta alterá-lo ou removê-lo
- **ENTÃO** o Inventário responde `409` com `LOTE_COM_VENDAS` e nada muda

#### Scenario: Alterar o próprio lote
- **QUANDO** o dono aumenta a quantidade de um lote sem vendas até a capacidade restante do setor
- **ENTÃO** a alteração é aceita, sem contar a quantidade antiga duas vezes

#### Scenario: Evento cancelado
- **QUANDO** o evento está `CANCELADO` e o dono cria um lote
- **ENTÃO** o Inventário responde `409`

### Requirement: Acesso aos lotes
As rotas de lotes DEVEM (MUST) exigir token válido (`401`) com o papel `ORGANIZADOR` (`403`), e um Organizador que não é o dono DEVE (MUST) receber `404`, igual ao evento inexistente. Um lote de outro evento NÃO DEVE (MUST NOT) ser alcançável por um evento próprio (`404`).

#### Scenario: Outro Organizador
- **QUANDO** um Organizador que não é o dono cria, lista, altera ou remove lotes do evento
- **ENTÃO** o Inventário responde `404` e nada muda

#### Scenario: Lote de outro evento
- **QUANDO** o dono usa o `loteId` de um lote de outro evento seu na rota deste evento
- **ENTÃO** o Inventário responde `404`

### Requirement: Mapa respeita os lotes
Ao substituir o mapa (US-19), o Inventário DEVE (MUST) recusar com `409` e o código `CAPACIDADE_ABAIXO_DOS_LOTES` um mapa que deixe a capacidade de um setor abaixo da soma das quantidades dos seus lotes, e com `SETOR_COM_LOTES` um mapa que remova (ou mude o tipo de) um setor que tenha lotes, sem alterar nada.

#### Scenario: Capacidade reduzida abaixo dos lotes
- **QUANDO** um setor de capacidade 500 tem lotes somando 400 e o novo mapa dá 300 ao setor
- **ENTÃO** o Inventário responde `409` com `CAPACIDADE_ABAIXO_DOS_LOTES` e o mapa não muda

#### Scenario: Setor com lotes removido
- **QUANDO** o novo mapa não contém um setor que tem lotes
- **ENTÃO** o Inventário responde `409` com `SETOR_COM_LOTES`

#### Scenario: Setor sem lotes
- **QUANDO** o novo mapa remove um setor sem lotes
- **ENTÃO** a substituição é aceita

### Requirement: Lotes na regra de publicação
A porta `ComposicaoEvento` DEVE (MUST) informar `possuiLote` verdadeiro quando ao menos um setor do evento tem lote, de modo que a publicação de um evento com imagem, data futura, mapa e lote seja aceita e `SEM_LOTE` deixe de ser uma pendência.

#### Scenario: Publicação completa
- **QUANDO** o dono publica um evento com imagem, data futura, um setor e um lote
- **ENTÃO** o Inventário responde `200` com o evento `PUBLICADO` e grava `event.published` na `outbox`

#### Scenario: Remover o único lote
- **QUANDO** o único lote de um rascunho é removido e o dono tenta publicar
- **ENTÃO** a resposta é `422` com `SEM_LOTE`
