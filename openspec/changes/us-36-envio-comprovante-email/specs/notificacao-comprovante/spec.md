# Spec Delta

## Purpose

Define o envio do comprovante da compra por e-mail pela Emissão: o consumo idempotente de `ticket.issued`, o registro da notificação com estado e tentativas, o e-mail com os ingressos e os PDFs anexados, a retentativa quando o servidor de e-mail está indisponível e a deduplicação por pedido.

## ADDED Requirements

### Requirement: Notificação registrada a partir de ticket.issued
A Emissão DEVE (MUST) consumir as mensagens `ticket.issued` (`schemaVersion` 1) de `emissao.ingressos`, no grupo de consumo `emissao`, e, numa transação com o registro da mensagem em `EVENTO_PROCESSADO`, criar uma `NOTIFICACAO` do canal `EMAIL` para o pedido, com estado `PENDENTE`, `tentativas` 0, o `clienteEmail` da mensagem como destinatário e envio previsto para já. O offset só é confirmado depois dessa transação. Mensagens inválidas (JSON inválido, `schemaVersion` diferente de 1, sem `pedidoId` ou sem `clienteEmail`) vão para `emissao.ingressos.DLT` sem retentativa; falhas transitórias seguem a política de retentativa da spec `emissao-ingressos`.

#### Scenario: Pedido emitido gera notificação pendente
- **QUANDO** chega um `ticket.issued` do pedido P com `clienteEmail` `maria@example.com`
- **ENTÃO** existe uma `NOTIFICACAO` de P, canal `EMAIL`, estado `PENDENTE`, destinatário `maria@example.com` e `tentativas` 0

#### Scenario: Mensagem inválida
- **QUANDO** chega em `emissao.ingressos` um `ticket.issued` sem `clienteEmail`
- **ENTÃO** a mensagem vai para `emissao.ingressos.DLT` sem retentativa e nenhuma notificação é criada

### Requirement: Um e-mail por pedido
A Emissão DEVE (MUST) ter no máximo uma `NOTIFICACAO` por (`pedido_id`, `canal`) e descartar, sem efeito, um `ticket.issued` já registrado em `EVENTO_PROCESSADO` ou de um pedido que já tem notificação. Uma notificação `ENVIADA` nunca é enviada de novo.

#### Scenario: Mesma mensagem entregue duas vezes
- **QUANDO** o mesmo `ticket.issued` é entregue duas vezes
- **ENTÃO** o pedido tem uma única `NOTIFICACAO`
- **E** o servidor de e-mail recebe um único e-mail do pedido

#### Scenario: Pedido republicado com outro eventId
- **QUANDO** chega um `ticket.issued` de um pedido que já tem notificação, com outro `eventId`
- **ENTÃO** nenhuma notificação nova é criada e nenhum e-mail novo é enviado

### Requirement: E-mail do comprovante com os PDFs
A Emissão DEVE (MUST) enviar, para cada `NOTIFICACAO` `PENDENTE` cujo envio está previsto, um e-mail pelo servidor SMTP configurado, do remetente configurado para o destinatário da notificação, com o assunto "Seus ingressos para <nome do evento>" e um corpo, em texto e em HTML, com o nome do comprador, o identificador do pedido, o nome, a data e a hora (horário de Brasília) e o local do evento e, para cada ingresso, o setor, o assento (ou "Pista — sem assento marcado"), o código e o preço unitário, além do valor total pago (a soma dos preços dos ingressos), com os valores no formato `R$ 1.234,56`. Cada ingresso do pedido vai anexado como `ingresso-<código>.pdf`, com o PDF lido pelo `pdf_ref`, sem ser regerado. Enviado o e-mail, a notificação passa a `ENVIADA`, com `enviada_em` e `tentativas` incrementado.

#### Scenario: Comprovante de um pedido com assento e pista
- **QUANDO** é enviada a notificação de um pedido com dois ingressos, um no assento "Fila C, assento 12" e outro de pista, do evento "Festival de Verão"
- **ENTÃO** o servidor de e-mail recebe um e-mail para o comprador com o assunto "Seus ingressos para Festival de Verão"
- **E** o corpo traz os dois códigos, "Fila C, assento 12" e "Pista — sem assento marcado", os preços "R$ 250,00" e "R$ 90,00" e o total "R$ 340,00"
- **E** o e-mail tem dois anexos `application/pdf`, cada um igual ao arquivo do `pdf_ref` do seu ingresso

#### Scenario: Notificação enviada
- **QUANDO** o servidor de e-mail aceita a mensagem
- **ENTÃO** a notificação fica `ENVIADA`, com `enviada_em` preenchido e `tentativas` 1

### Requirement: Retentativa sem afetar a compra
Uma falha no envio DEVE (MUST) manter a notificação `PENDENTE`, incrementar `tentativas`, gravar o erro em `ultimo_erro` e adiar o próximo envio com espera crescente (por padrão 1, 2, 4 e 8 minutos), sem afetar a emissão dos ingressos nem o consumo de outras mensagens. Depois do número máximo de tentativas (por padrão 5), a notificação passa a `FALHA`, não é mais enviada e o fato é registrado em log de erro.

#### Scenario: Servidor de e-mail indisponível e depois disponível
- **QUANDO** o primeiro envio de uma notificação falha porque o servidor de e-mail está fora do ar, e o servidor volta antes da próxima tentativa
- **ENTÃO** depois da primeira falha a notificação continua `PENDENTE`, com `tentativas` 1, `ultimo_erro` preenchido e o próximo envio adiado
- **E** a tentativa seguinte envia o e-mail e a notificação fica `ENVIADA` com `tentativas` 2

#### Scenario: Falha em todas as tentativas
- **QUANDO** o envio de uma notificação falha em todas as tentativas
- **ENTÃO** a notificação fica `FALHA`, com `tentativas` igual ao máximo e o último erro registrado
- **E** ela não é enviada de novo

#### Scenario: Compra não é afetada
- **QUANDO** o servidor de e-mail está fora do ar e chega um `order.paid`
- **ENTÃO** os ingressos do pedido são emitidos e o `ticket.issued` é publicado normalmente

### Requirement: Servidor de e-mail obrigatório
A Emissão DEVE (MUST) recusar a subida, informando o nome das variáveis, quando `SMTP_HOST` ou `SMTP_PORT` está ausente.

#### Scenario: Sem servidor de e-mail
- **QUANDO** a Emissão sobe sem `SMTP_HOST` e sem `SMTP_PORT`
- **ENTÃO** a subida falha com uma mensagem que cita `SMTP_HOST` e `SMTP_PORT`
