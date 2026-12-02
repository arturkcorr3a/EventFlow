# Proposal

## Why

A US-36 ([cartão no Trello](https://trello.com/c/O8dIlWbw)), do épico E6 (Emissão de ingressos e notificações), pede que o Cliente receba o comprovante e os ingressos por e-mail, para tê-los mesmo sem entrar na plataforma. Hoje a Emissão já emite os ingressos com os PDFs (US-34 e US-35) e publica `ticket.issued` em `emissao.ingressos`, mas ninguém avisa o comprador.

Critérios de aceitação da história:

1. Ao consumir `ticket.issued`, envia e-mail com o comprovante e os PDFs anexados.
2. Indisponibilidade do servidor de e-mail não afeta a compra: o envio é retentado e registrado.
3. Um mesmo pedido não gera e-mails duplicados.

Checklist do cartão: US-36.1 consumidor de `ticket.issued` e modelo de e-mail; US-36.2 envio via SMTP (Mailpit no ambiente local); US-36.3 registro de notificações com status e retentativa; US-36.4 deduplicação por pedido.

## What Changes

- **Consumidor de `ticket.issued`.** A Emissão passa a ler o próprio tópico `emissao.ingressos` no grupo `emissao` (a mensageria, decisão 4, já define que o e-mail é disparado pela Emissão ao consumir `ticket.issued`) e, numa transação com o registro em `EVENTO_PROCESSADO`, cria uma `NOTIFICACAO` `PENDENTE` do canal `EMAIL` para o pedido, com o e-mail do comprador. Mensagens inválidas vão para `emissao.ingressos.DLT`, com a mesma política de retentativa da US-34.
- **Envio separado do consumo.** Um worker envia as notificações pendentes pelo SMTP (Mailpit no Compose). Assim, um servidor de e-mail fora do ar não segura o consumo de mensagens nem a compra: a notificação continua `PENDENTE`, com `tentativas` e `ultimo_erro` atualizados, e é retentada com espera crescente. Esgotadas as tentativas, passa a `FALHA`, com log de erro.
- **Conteúdo do e-mail.** Assunto com o nome do evento; corpo em texto e HTML com o nome do comprador, o pedido, o evento, a data e a hora, o local, a lista de ingressos (setor, assento ou pista, código e preço) e o valor total pago; um PDF anexado por ingresso, lido pelo `pdf_ref` sem ser regerado (US-35). Os dados vêm das cópias gravadas em `INGRESSO`.
- **Deduplicação.** Restrição única em (`pedido_id`, `canal`) e `EVENTO_PROCESSADO`: uma mensagem repetida ou republicada não cria outra notificação, e uma notificação `ENVIADA` nunca é enviada de novo.
- **Configuração.** `SMTP_HOST` e `SMTP_PORT` deixam de ser reservadas e passam a ser obrigatórias, com o remetente e a política de retentativa configuráveis.

Fora do escopo: outros canais além de e-mail, reenvio manual pela SPA, aviso por WebSocket (US-37) e alerta de notificações em `FALHA` no painel operacional (US-44).

## Capabilities

### New Capabilities

- `notificacao-comprovante`: consumo idempotente de `ticket.issued`, registro da notificação com estado e tentativas, envio do e-mail do comprovante com os valores pagos e os PDFs anexados pelo SMTP, retentativa com espera crescente e deduplicação por pedido.

### Modified Capabilities

Nenhuma. As specs `ingresso-pdf` e `emissao-ingressos` são usadas sem mudança de comportamento.

## Impact

- **Emissão (`services/emissao`):** migração `V5__notificacao.sql`; código novo em `domain` (`Notificacao`, `EstadoNotificacao`, política de retentativa, `IngressosEmitidos` lido do `ticket.issued`), `application` (`NotificacaoService` e `EnvioComprovanteService`, portas de notificação, de leitura dos ingressos do pedido e de envio de e-mail), `persistence`, `messaging` (consumidor de `ticket.issued`), `workers` (envio das pendentes) e um adaptador de e-mail (`JavaMailSender`). Dependência nova: `spring-boot-starter-mail`.
- **Configuração:** `SMTP_HOST` e `SMTP_PORT` passam a ser obrigatórias; o Compose já as passa (Mailpit). Os ITs que já existem recebem um SMTP qualquer com o worker desligado.
- **Valores:** o preço de cada ingresso vem de `INGRESSO.preco_unitario`, que a US-34 passou a gravar a partir do `order.paid` (decidido na revisão desta proposta; a US-34 também acrescentou `valorTotal` e `precoUnitario` ao `ticket.issued`). O total do comprovante é a soma dos preços dos ingressos do pedido.
- **Documentos:** `services/emissao/README.md`, `docs/estrutura-mensageria-kafka.md` (estado atual), `docs/modelo-dados-conceitual.md` (`NOTIFICACAO` com `proxima_tentativa_em`, estado atual) e `docs/arquitetura-c4.md` (estado atual), só nas linhas da US-36.
