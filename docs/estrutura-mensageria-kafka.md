# Estrutura de Mensageria no Kafka — EventFlow

> Atende à história US-06 (estrutura de mensageria no Kafka): cada tópico tem nome, chave de partição, número de partições, produtor, consumidores e esquema da mensagem, e há política de retentativa e tópico de mensagens mortas (DLQ) definidos.

## 1. Visão geral

O EventFlow usa o Apache Kafka para a comunicação assíncrona entre os microsserviços. Quando uma operação relevante acontece, o serviço dono do dado publica um evento num tópico, e os serviços interessados o consomem no seu próprio ritmo. Assim, a geração do PDF, o envio do e-mail, a confirmação dos assentos e a agregação de métricas não seguram a requisição do comprador, e um serviço fora do ar não derruba os demais.

| Item | Escolha |
|---|---|
| Broker | Apache Kafka em modo KRaft (sem ZooKeeper), um broker no ambiente Docker Compose (US-09) |
| UI de mensageria | Kafka UI, para inspecionar tópicos, partições, mensagens, grupos de consumo e *consumer lag* |
| Formato das mensagens | JSON com envelope comum (seção 4) |
| Publicação de eventos de domínio | Transactional Outbox: o evento é gravado na tabela `OUTBOX` na mesma transação da mudança de estado, e um *worker* o publica (US-31) |
| Consumo | Idempotente: o `eventId` é gravado em `EVENTO_PROCESSADO` na mesma transação que aplica o efeito |
| Garantia de entrega | Ao menos uma vez (*at-least-once*), com efeito único garantido pela idempotência do consumidor |
| Falhas no consumo | Retentativa com *backoff* exponencial e, ao esgotar, envio ao tópico de mensagens mortas `<tópico>.DLT` (seção 6) |

As regras de negócio que motivam essa estrutura (zero sobre-venda, expiração estrita da reserva em 10 minutos, emissão sem duplicidade) estão na [arquitetura C4](arquitetura-c4.md) e no [modelo de dados conceitual](modelo-dados-conceitual.md).

## 2. Decisões de nomenclatura e organização

Esta seção concilia a primeira versão deste documento com a arquitetura C4 (seção 8, decisão 6) e o modelo de dados (US-05).

| # | Decisão | Motivo |
|---|---|---|
| 1 | **Um tópico por agregado**, e não um tópico por tipo de evento. Os eventos de uma reserva (`reservation.created`, `reservation.expired`, `reservation.cancelled`) trafegam todos em `inventario.reservas`. | O Kafka só garante ordem dentro de uma partição de um tópico. Com um tópico por tipo de evento (`reservas-criadas`, `reservas-expiradas`), um consumidor poderia ler a expiração de uma reserva antes da criação. A chave de partição pelo identificador do agregado (decisão 6 da arquitetura C4) só preserva a ordem causal se todos os eventos do agregado estiverem no mesmo tópico. |
| 2 | **Nome do tópico no formato `<serviço produtor>.<agregado no plural>`**, em português, como `checkout.pedidos`. | O prefixo identifica o único serviço que pode publicar no tópico e evita a ambiguidade entre "eventos" (shows) e "eventos" (mensagens). Os termos de domínio ficam em português, como no código. |
| 3 | **Tipo do evento (`eventType`) no formato canônico do backlog**, em inglês e com ponto: `event.published`, `reservation.created`, `order.paid`, `ticket.issued`. | É a convenção já usada no backlog, no modelo de dados e na arquitetura C4. O exemplo `PAGAMENTO_CONFIRMADO` da primeira versão deste documento foi substituído por `order.paid`. |
| 4 | **Sem tópico de notificações pendentes.** O e-mail é disparado pela própria Emissão ao consumir `ticket.issued`. | O modelo de dados (seção 7) já prevê que a Emissão consome `ticket.issued`, e a tabela `NOTIFICACAO` guarda estado e tentativas do envio. Um tópico separado seria publicado e consumido pelo mesmo serviço sem ganho. |
| 5 | **Recusa de pagamento como transição de pedido.** Não há tópico `pagamentos-recusados`: a recusa é um `order.status-changed` (de `AGUARDANDO` para `RESERVADO`) em `checkout.pedidos`. | A US-30 define a recusa como volta do pedido a `RESERVADO`, e a US-37 exige que todas as mudanças de estado do pedido cheguem à tela. Um único tipo de evento cobre as duas necessidades. |

Correspondência com os tópicos da primeira versão:

| Tópico da primeira versão | Onde ficou |
|---|---|
| `reservas-criadas` | `inventario.reservas`, `eventType` `reservation.created` |
| `reservas-expiradas` | `inventario.reservas`, `eventType` `reservation.expired` |
| `pagamentos-confirmados` | `checkout.pedidos`, `eventType` `order.paid` |
| `pagamentos-recusados` | `checkout.pedidos`, `eventType` `order.status-changed` |
| `ingressos-emitidos` | `emissao.ingressos`, `eventType` `ticket.issued` |
| `notificacoes-pendentes` | Removido (decisão 4) |

## 3. Tópicos

### 3.1 Catálogo

| Tópico | Tipos de evento | Chave de partição | Partições | Produtor | Consumidores (grupo de consumo) | Retenção |
|---|---|---|---|---|---|---|
| `inventario.eventos` | `event.published` | `eventoId` | 3 | Inventário (outbox) | `telemetria` | 7 dias |
| `inventario.reservas` | `reservation.created`, `reservation.expired`, `reservation.cancelled` | `reservaId` | 6 | Inventário (outbox) | `checkout`, `telemetria`, `emissao` | 7 dias |
| `checkout.pedidos` | `order.status-changed`, `order.paid` | `pedidoId` | 6 | Checkout (outbox) | `inventario`, `emissao`, `telemetria` | 7 dias |
| `emissao.ingressos` | `ticket.issued` | `pedidoId` | 3 | Emissão (outbox) | `emissao`, `telemetria` | 7 dias |
| `telemetria.navegacao` | `navigation.recorded` | `sessaoId` | 6 | Telemetria (publicação direta, sem outbox) | `telemetria` | 3 dias |

Cada tópico acima tem um tópico de mensagens mortas com o sufixo `.DLT` (seção 6.2), com o mesmo número de partições e retenção de 14 dias.

O grupo de consumo tem o nome do serviço. Várias instâncias de um mesmo serviço dividem as partições do tópico; serviços diferentes leem todas as mensagens, cada um no seu grupo.

### 3.2 Quem consome o quê

| Consumidor | Tópico | Tipos tratados | Efeito | História |
|---|---|---|---|---|
| Checkout | `inventario.reservas` | `reservation.expired`, `reservation.cancelled` | Leva o pedido da reserva a `EXPIRADO`, com o motivo `RESERVA_EXPIRADA` ou `RESERVA_CANCELADA`; reserva sem pedido não tem efeito | US-32 |
| Telemetria | `inventario.eventos` | `event.published` | Preenche `EVENTO_REF` e `SETOR_REF` | US-42 |
| Telemetria | `inventario.reservas` | Todos | Conta reservas criadas, expiradas e canceladas por janela | US-42 |
| Telemetria | `checkout.pedidos` | `order.paid` | Conta pedidos pagos, receita e lugares vendidos por setor | US-42, US-43 |
| Telemetria | `emissao.ingressos` | `ticket.issued` | Conta ingressos vendidos | US-42 |
| Telemetria | `telemetria.navegacao` | `navigation.recorded` | Grava `EVENTO_NAVEGACAO` e conta visitas | US-41, US-42 |
| Inventário | `checkout.pedidos` | `order.paid` | Confirma a reserva e marca os assentos como `VENDIDO`, só se a reserva estiver `ATIVA` e no prazo; senão registra o conflito (seção 6.2) | US-32 |
| Emissão | `checkout.pedidos` | `order.paid` | Emite um ingresso por item do pedido | US-34 |
| Emissão | `checkout.pedidos` | `order.status-changed` | Repassa a mudança de estado ao comprador por WebSocket | US-37 |
| Emissão | `emissao.ingressos` | `ticket.issued` | Envia o comprovante por e-mail e avisa o comprador por WebSocket | US-36, US-37 |
| Emissão | `inventario.reservas` | Todos | Atualiza o mapa de assentos aberto por WebSocket | US-22 |

Um consumidor ignora os tipos de evento que não trata, sem gravar nada e sem erro. Isso permite acrescentar tipos a um tópico sem quebrar quem já o consome.

### 3.3 Fluxo principal

```mermaid
flowchart LR
    INV[Inventário] -->|reservation.*| T_RES[[inventario.reservas]]
    INV -->|event.published| T_EVT[[inventario.eventos]]
    CHK[Checkout] -->|order.status-changed<br/>order.paid| T_PED[[checkout.pedidos]]
    EMI[Emissão] -->|ticket.issued| T_ING[[emissao.ingressos]]
    TEL[Telemetria] -->|navigation.recorded| T_NAV[[telemetria.navegacao]]

    T_RES --> CHK
    T_RES --> EMI
    T_RES --> TEL
    T_EVT --> TEL
    T_PED --> INV
    T_PED --> EMI
    T_PED --> TEL
    T_ING --> EMI
    T_ING --> TEL
    T_NAV --> TEL
```

### 3.4 Por que esses números de partições

- As partições limitam quantas instâncias de um serviço consomem o mesmo tópico em paralelo. Os tópicos do pico de vendas (reservas, pedidos e navegação) têm 6 partições; os de menor volume (eventos publicados e ingressos), 3.
- A chave pelo agregado espalha a carga, pois cada reserva e cada pedido têm identificador próprio. A navegação usa `sessaoId`, e não `eventoId`: na abertura de vendas quase todo o tráfego é de um único evento, e a chave por evento concentraria tudo numa partição. A navegação não depende de ordem, pois a Telemetria só soma contagens.
- O ambiente de desenvolvimento tem um único broker, então o fator de replicação é 1. Em produção seriam 3 réplicas com `min.insync.replicas=2`, o que não muda a estrutura dos tópicos.

## 4. Envelope das mensagens

Toda mensagem é um JSON com o mesmo envelope:

| Campo | Tipo | Descrição |
|---|---|---|
| `eventId` | UUID | Identificador único da mensagem. Nos eventos de domínio é o `OUTBOX.id`; é o valor que o consumidor grava em `EVENTO_PROCESSADO.evento_id` |
| `eventType` | texto | Tipo do evento (seção 5) |
| `schemaVersion` | inteiro | Versão do esquema do `payload` para aquele `eventType`, começando em 1 |
| `timestamp` | data e hora ISO 8601 (UTC) | Momento em que o fato ocorreu (`OUTBOX.criado_em`) |
| `source` | texto | Serviço produtor: `inventario`, `checkout`, `emissao` ou `telemetria` |
| `aggregateId` | UUID | Identificador do agregado; é também a chave da mensagem no Kafka |
| `payload` | objeto | Dados do evento (seção 5) |

Os campos do envelope ficam em inglês; os do `payload` usam os termos de domínio em português, como as entidades do [modelo de dados](modelo-dados-conceitual.md).

Regras de evolução: acrescentar um campo opcional ao `payload` não muda a `schemaVersion`, e o consumidor ignora campos que não conhece. Remover ou mudar o sentido de um campo exige nova `schemaVersion`, e o produtor publica as duas versões até que todos os consumidores tenham migrado.

Exemplo:

```json
{
  "eventId": "6f1c2a7e-3d4b-4c55-9a1e-2b7d9c0e8f11",
  "eventType": "order.paid",
  "schemaVersion": 1,
  "timestamp": "2026-11-04T18:30:00Z",
  "source": "checkout",
  "aggregateId": "0b9d5e2c-7a14-4f3e-8c61-5d2e9a4b7c30",
  "payload": {
    "pedidoId": "0b9d5e2c-7a14-4f3e-8c61-5d2e9a4b7c30",
    "reservaId": "e2a4c6f8-1b3d-4e5f-9a7b-c8d0e2f4a6b8",
    "eventoId": "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d",
    "eventoNome": "Festival de Verão",
    "eventoDataHora": "2027-01-15T22:00:00Z",
    "eventoLocal": "Arena Porto Alegre",
    "clienteId": "5c6d7e8f-9a0b-4c1d-8e2f-3a4b5c6d7e8f",
    "clienteNome": "Maria Silva",
    "clienteEmail": "maria@example.com",
    "valorTotal": 500.00,
    "pagoEm": "2026-11-04T18:30:00Z",
    "itens": [
      {
        "itemPedidoId": "7d8e9f0a-1b2c-4d3e-8f4a-5b6c7d8e9f0a",
        "setorId": "9e0f1a2b-3c4d-4e5f-8a6b-7c8d9e0f1a2b",
        "setorNome": "Cadeira Inferior",
        "assentoId": "1f2a3b4c-5d6e-4f7a-8b9c-0d1e2f3a4b5c",
        "assentoRotulo": "Fila C, assento 12",
        "precoUnitario": 250.00
      }
    ]
  }
}
```

## 5. Esquema dos eventos

Valores monetários são números decimais com duas casas; datas são ISO 8601 em UTC. Campos marcados com "ou nulo" ficam vazios em setor de pista, que não tem assento.

### 5.1 `event.published` (`inventario.eventos`)

Publicado quando o Organizador publica um evento. Leva os setores e a capacidade, que a Telemetria precisa para calcular a ocupação (modelo de dados, seção 8).

| Campo | Tipo |
|---|---|
| `eventoId` | UUID |
| `organizadorUsuarioId` | UUID |
| `nome` | texto |
| `dataHora` | data e hora |
| `local` | texto |
| `setores[]` | lista de `{ setorId, nome, tipo (NUMERADO, PISTA), capacidade }` |

### 5.2 `reservation.created`, `reservation.expired`, `reservation.cancelled` (`inventario.reservas`)

Os três tipos têm o mesmo `payload`, para que o mapa de assentos (US-22) saiba quais lugares mudaram em qualquer um deles.

| Campo | Tipo | Observação |
|---|---|---|
| `reservaId` | UUID | |
| `eventoId` | UUID | |
| `clienteId` | UUID | |
| `estado` | `ATIVA`, `EXPIRADA` ou `CANCELADA` | Estado da reserva após o evento |
| `criadaEm` | data e hora | |
| `expiraEm` | data e hora | `criadaEm` + 10 minutos |
| `encerradaEm` | data e hora ou nulo | Preenchido em `expired` e `cancelled` |
| `itens[]` | lista de `{ setorId, loteId, assentoId ou nulo, precoUnitario }` | |

### 5.3 `order.status-changed` (`checkout.pedidos`)

Publicado a cada transição aceita da máquina de estados do pedido, inclusive a recusa de pagamento. A transição para `PAGO` publica `order.paid` em vez deste tipo.

| Campo | Tipo | Observação |
|---|---|---|
| `pedidoId` | UUID | |
| `reservaId` | UUID | |
| `eventoId` | UUID | |
| `clienteId` | UUID | Usado pela Emissão para entregar o aviso só ao dono do pedido (US-37) |
| `estadoOrigem` | `CRIADO`, `RESERVADO`, `AGUARDANDO` | |
| `estadoDestino` | `RESERVADO`, `AGUARDANDO`, `EXPIRADO` | |
| `motivo` | texto ou nulo | Por exemplo, `PAGAMENTO_INICIADO`, `PAGAMENTO_RECUSADO`, `PAGAMENTO_FALHOU` (erro do gateway, que devolve o pedido a `RESERVADO`; US-30), `RESERVA_EXPIRADA` ou `RESERVA_CANCELADA` (cancelamento da reserva, que também leva a `EXPIRADO`) |

### 5.4 `order.paid` (`checkout.pedidos`)

Publicado quando o pedido chega a `PAGO`. Leva as cópias de `PEDIDO` e `ITEM_PEDIDO`, pois a Emissão não acessa o banco do Checkout e precisa desses dados para o ingresso e o e-mail (modelo de dados, seção 6). Campos no exemplo da seção 4.

| Campo | Tipo |
|---|---|
| `pedidoId`, `reservaId`, `eventoId`, `clienteId` | UUID |
| `eventoNome`, `eventoLocal` | texto |
| `eventoDataHora` | data e hora |
| `clienteNome`, `clienteEmail` | texto |
| `valorTotal` | decimal |
| `pagoEm` | data e hora |
| `itens[]` | lista de `{ itemPedidoId, setorId, setorNome, assentoId ou nulo, assentoRotulo ou nulo, precoUnitario }` |

### 5.5 `ticket.issued` (`emissao.ingressos`)

Uma mensagem por pedido, com todos os ingressos emitidos, para que o comprador receba um único e-mail (restrição única em `NOTIFICACAO` por pedido e canal).

| Campo | Tipo |
|---|---|
| `pedidoId`, `eventoId`, `clienteId` | UUID |
| `clienteNome`, `clienteEmail` | texto |
| `emitidoEm` | data e hora |
| `ingressos[]` | lista de `{ ingressoId, itemPedidoId, setorId, assentoId ou nulo, codigo }` |

### 5.6 `navigation.recorded` (`telemetria.navegacao`)

Publicado pela API de coleta da Telemetria, direto no Kafka e sem outbox: a perda eventual de um clique é aceitável e a coleta não pode atrasar a navegação (modelo de dados, seção 8). O `eventId` é gerado pela API de coleta.

| Campo | Tipo | Observação |
|---|---|---|
| `eventoId` | UUID | |
| `sessaoId` | texto | Chave da mensagem |
| `clienteId` | UUID ou nulo | Nulo quando o visitante não está autenticado |
| `tipo` | `VISUALIZACAO_EVENTO`, `SELECAO_ASSENTO`, `INICIO_CHECKOUT` | |
| `setorId` | UUID ou nulo | Preenchido em `SELECAO_ASSENTO` |
| `ocorridoEm` | data e hora | |

## 6. Confiabilidade

### 6.1 Produtores

| Produtor | Configuração | Comportamento em falha |
|---|---|---|
| *Worker* do Outbox (Inventário, Checkout, Emissão) | `acks=all` e `enable.idempotence=true`; publica as linhas pendentes em ordem de `sequencia` | Se o Kafka estiver fora, a linha continua com `publicado_em` vazio e é tentada de novo no próximo ciclo. Nada se perde, e a contagem de pendentes alimenta o painel operacional (US-44) |
| API de coleta de navegação (Telemetria) | `acks=1`, sem outbox | A API responde `202` mesmo se a publicação falhar, e o clique é descartado com registro em log |

O *worker* pode publicar a mesma linha duas vezes se cair entre publicar e marcar `publicado_em`. Por isso todo consumidor é idempotente.

### 6.2 Consumidores, retentativa e DLQ

- **Confirmação manual do offset.** O offset só é confirmado depois que a transação que aplica o efeito e grava `EVENTO_PROCESSADO` é concluída. Se o serviço cair no meio, a mensagem é relida e descartada pela idempotência, caso o efeito já tenha sido gravado.
- **Retentativa com *backoff* exponencial.** Uma falha transitória (banco indisponível, *timeout*, conflito de versão) é retentada no próprio consumidor 3 vezes, com espera de 1 s, 2 s e 4 s.
- **Tópico de mensagens mortas.** Esgotadas as tentativas, a mensagem vai para `<tópico>.DLT` (por exemplo, `checkout.pedidos.DLT`), na mesma partição de origem, e o consumidor segue para a próxima mensagem. A mensagem morta leva nos cabeçalhos o tópico, a partição e o offset de origem, o grupo de consumo que falhou e a exceção.
- **Falhas que não adiantam retentar.** JSON inválido, `eventType` ou `schemaVersion` desconhecidos para um tipo tratado e violação de regra de negócio vão direto para a DLT, sem retentativa.
- **Exceção: pagamento de reserva encerrada (US-32).** Um `order.paid` cuja reserva já expirou, foi cancelada, venceu ou não existe não vai para a DLT: o Inventário não vende de novo, registra o conflito (log `WARN` e a métrica `eventflow_reserva_pagamento_conflito_total`), grava a `EVENTO_PROCESSADO` e conclui a mensagem. O conflito é um fato a compensar (US-30), não uma mensagem a reprocessar ([modelo de dados](modelo-dados-conceitual.md), seção 12, ponto 1).
- **Reprocessamento.** Depois de corrigida a causa, a mensagem é republicada no tópico de origem. Os grupos que já a tinham processado a descartam pela `EVENTO_PROCESSADO`.
- **Monitoramento.** O volume de mensagens nas DLTs e o *consumer lag* de cada grupo aparecem no painel operacional (US-44) e na Kafka UI.

No Spring Kafka, essa política corresponde ao `DefaultErrorHandler` com `ExponentialBackOff` e `DeadLetterPublishingRecoverer`, cujo destino padrão já é `<tópico>.DLT` na mesma partição.

### 6.3 Retenção e idempotência

A retenção dos tópicos de domínio é de 7 dias, e a das DLTs, de 14 dias, tempo para investigar e reprocessar uma falha. As linhas de `EVENTO_PROCESSADO` só podem ser apagadas depois de vencida a retenção do tópico de origem, pois uma mensagem ainda reprocessável precisa continuar sendo reconhecida (modelo de dados, seção 9.2).

## 7. Criação dos tópicos

Os tópicos não são criados automaticamente pelo broker (`auto.create.topics.enable=false`), para que um erro de digitação num produtor não crie um tópico novo em silêncio. No ambiente Docker Compose, o contêiner de inicialização `kafka-init` executa [`infra/kafka/create-topics.sh`](../infra/kafka/create-topics.sh), que cria os tópicos desta seção e suas DLTs na subida, com as partições e retenções da seção 3.1 (US-09). A tabela abaixo e o script mudam juntos, no mesmo PR.

| Tópico | Partições | `retention.ms` |
|---|---|---|
| `inventario.eventos` e `inventario.eventos.DLT` | 3 | 7 dias e 14 dias |
| `inventario.reservas` e `inventario.reservas.DLT` | 6 | 7 dias e 14 dias |
| `checkout.pedidos` e `checkout.pedidos.DLT` | 6 | 7 dias e 14 dias |
| `emissao.ingressos` e `emissao.ingressos.DLT` | 3 | 7 dias e 14 dias |
| `telemetria.navegacao` e `telemetria.navegacao.DLT` | 6 | 3 dias e 14 dias |

## 8. Testes

Os testes de integração de produtores e consumidores usam o Kafka real via Testcontainers, conforme a [pipeline de desenvolvimento](pipeline-desenvolvimento.md). Para cada consumidor, eles verificam pelo menos: o efeito de uma mensagem válida, o descarte de uma mensagem repetida e o envio à DLT depois das tentativas.

## 9. Estado atual

| Item | Situação |
|---|---|
| Contrato dos tópicos e eventos | Definido neste documento |
| Criação automática dos tópicos no Docker Compose | Implementada na US-09: contêiner `kafka-init` com [`infra/kafka/create-topics.sh`](../infra/kafka/create-topics.sh), verificada por [`scripts/check-environment.sh`](../scripts/check-environment.sh) |
| Produtor do `event.published` (Inventário) | Implementado na US-18: linha na `outbox` na transação da publicação e worker `OutboxRelay`, com `acks=all`, produtor idempotente e `FOR UPDATE SKIP LOCKED`. `setores[]` sai vazio até as US-19 e US-20 |
| Produtores do `reservation.created`, do `reservation.expired` e do `reservation.cancelled` (Inventário) | Implementados nas US-23, US-24 e US-25, pela mesma outbox e pelo mesmo worker, no tópico `inventario.reservas` |
| Produtor `navigation.recorded` e consumidores da Telemetria | Implementados na US-41: publicação assíncrona (`acks=1`, chave `sessaoId`, sem outbox) em `telemetria.navegacao` e consumidores idempotentes (`evento_processado`, backoff exponencial 1 s / 2 s / 4 s e `<tópico>.DLT`) nos cinco tópicos no grupo `telemetria` |
| Worker do Outbox do Checkout | Implementado na US-31: tabela `outbox` no `checkout_db`, worker `OutboxRelay` publicando em `checkout.pedidos` (agregado `PEDIDO`) com `acks=all`, produtor idempotente, ordem de `sequencia`, parada na primeira falha e *advisory lock* para uma instância publicar por vez. Os produtores de `order.status-changed` e `order.paid` entram com as US-27 e US-30 |
| Consumidores do Checkout (`inventario.reservas`) e do Inventário (`checkout.pedidos`) | Implementados na US-32, no padrão da Telemetria: grupos `checkout` e `inventario`, `EVENTO_PROCESSADO` na transação do efeito, confirmação do offset por mensagem, *backoff* 1 s / 2 s / 4 s e `<tópico>.DLT` na mesma partição, com a exceção do conflito de pagamento da seção 6.2 |
| Demais produtores (Outbox) e consumidores | Não implementados (US-34, US-36, US-37) |

Este documento deve ser atualizado nos Pacotes 3 e 4 se a implementação mudar algum contrato.

## 10. Relação com os demais documentos

Este documento é item de configuração e segue o fluxo de [`processo-gcs.md`](processo-gcs.md). Mudanças de contrato de mensageria seguem o mesmo fluxo de branch, PR e revisão (seção 10 do processo de GCS).

- **[Arquitetura C4](arquitetura-c4.md) (US-04):** mostra os produtores e consumidores nos Níveis 2 e 3; a decisão 6 da seção 8 define a nomenclatura e a chave de partição adotadas aqui.
- **[Modelo de dados conceitual](modelo-dados-conceitual.md) (US-05):** define as tabelas `OUTBOX` e `EVENTO_PROCESSADO` e as cópias de dados que os eventos precisam levar.
- **[Pipeline de desenvolvimento](pipeline-desenvolvimento.md) (US-07):** executa os testes de integração com Kafka real e o *smoke test* do ambiente Docker Compose.
