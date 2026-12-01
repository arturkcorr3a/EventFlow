# Proposal

## Why

A US-34 ([cartão no Trello](https://trello.com/c/Knw9gBaT)), do épico E6 (Emissão de ingressos e notificações), pede que os ingressos sejam emitidos automaticamente assim que o pagamento for confirmado, sem nenhuma ação manual. Hoje a Emissão já sabe gerar o documento de um ingresso (código, `qr_token` e PDF, US-35), mas ninguém o chama: o serviço não consome o Kafka, não tem a tabela `INGRESSO` e não publica nada.

Critérios de aceitação da história:

1. O serviço de Emissão consome `order.paid` e cria um ingresso por assento do pedido.
2. Reprocessar a mesma mensagem não cria ingresso duplicado (restrição única por pedido e assento, mais tabela de eventos processados).
3. Falhas transitórias são retentadas com backoff; após N tentativas a mensagem vai para a DLQ.
4. A emissão publica `ticket.issued` via Outbox.

Checklist do cartão: US-34.1 consumidor de `order.paid` com commit manual de offset após a transação; US-34.2 deduplicação por eventos processados e restrição única; US-34.3 retentativa com backoff e tópico DLQ; US-34.4 publicar `ticket.issued` via Outbox; US-34.5 teste de integração com mensagem duplicada (Testcontainers Kafka e PostgreSQL).

O Checkout, que publica `order.paid`, ainda não existe (US-27 a US-31). O contrato da mensagem já está fixado em `docs/estrutura-mensageria-kafka.md` (seções 4 e 5.4), então a Emissão é construída e testada contra ele, publicando mensagens nesse formato nos testes.

## What Changes

- **Consumidor de `order.paid`.** A Emissão passa a ler `checkout.pedidos` no grupo `emissao`, trata só `order.paid` (`schemaVersion` 1) e ignora os demais tipos do tópico. O offset de cada mensagem só é confirmado depois que a transação da emissão é concluída.
- **Emissão do pedido.** Numa única transação: registra a mensagem em `EVENTO_PROCESSADO`, cria um `INGRESSO` por item do pedido (o item é um lugar, então a pista também gera um ingresso por lugar), com as cópias do evento, do setor, do assento, do titular e do preço unitário, o código, o `emitido_em`, o `qr_token` e o `pdf_ref` produzidos pelo caso de uso da US-35, e grava `ticket.issued` na `outbox`.
- **Idempotência.** Uma mensagem já registrada em `EVENTO_PROCESSADO` é descartada sem efeito. Como última barreira, `INGRESSO` tem restrição única em (`pedido_id`, `item_pedido_id`), e também em (`evento_id`, `assento_id`) quando há assento, para que um assento nunca tenha dois ingressos.
- **Retentativa e DLT.** Falhas transitórias são retentadas 3 vezes, com espera de 1 s, 2 s e 4 s; esgotadas as tentativas, a mensagem vai para `checkout.pedidos.DLT`, na mesma partição, e o consumidor segue. JSON inválido, `schemaVersion` desconhecida, conteúdo inválido e assento que já tem ingresso vão direto para a DLT, sem retentativa.
- **Outbox da Emissão.** Tabela `outbox` e worker de relay no mesmo padrão do Inventário (US-18), com `acks=all` e produtor idempotente, publicando `ticket.issued` em `emissao.ingressos` com a chave `pedidoId` e o envelope comum. O `payload` leva também `valorTotal` e o `precoUnitario` de cada ingresso, para o comprovante da US-36.
- **Configuração.** `KAFKA_BOOTSTRAP_SERVERS` deixa de ser reservada e passa a ser obrigatória.

Fora do escopo: e-mail do comprovante (US-36) e aviso por WebSocket (US-37), que consomem `ticket.issued`; rota de consulta ou download dos ingressos; alerta no painel operacional para a DLT (US-44); limpeza das linhas antigas de `EVENTO_PROCESSADO` e da `outbox`; e o Checkout, que publica `order.paid`.

## Capabilities

### New Capabilities

- `emissao-ingressos`: consumo idempotente de `order.paid`, criação dos ingressos com o documento da US-35, retentativa e DLT, e a publicação de `ticket.issued` pelo Outbox da Emissão.

### Modified Capabilities

Nenhuma. A spec `ingresso-pdf` (US-35) é usada sem mudança de comportamento.

## Impact

- **Emissão (`services/emissao`):** migrações `V2__ingresso.sql`, `V3__evento_processado.sql` e `V4__outbox.sql`; código novo em `domain` (pedido pago, ingresso, regras do conteúdo), `application` (`EmissaoIngressosService`, `OutboxRelayService` e portas), `persistence` (repositórios JDBC), `messaging` (consumidor, configuração de retentativa e DLT, publicador do Outbox) e `workers` (relay). Dependências novas: `spring-boot-starter-kafka` e, nos testes, `testcontainers-kafka`.
- **Configuração:** `KAFKA_BOOTSTRAP_SERVERS` entra no `RequiredEnvironmentVariables`; o Compose já a passa. Os testes de integração que já existem recebem um endereço de Kafka e o consumidor e o relay desligados.
- **Documentos:** `services/emissao/README.md`, `docs/estrutura-mensageria-kafka.md` (estado atual dos produtores e consumidores), `docs/modelo-dados-conceitual.md` (`INGRESSO` com `setor_id`, estado atual) e `docs/arquitetura-c4.md` (estado atual), só nas linhas da US-34.
