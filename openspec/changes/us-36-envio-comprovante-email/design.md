# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/notificacao-comprovante/spec.md`.

Estado atual que molda a abordagem (branch criada a partir da US-34, que por sua vez sai da US-35; as duas ainda não estão na `develop`):

- **Emissão:** consome `order.paid`, grava `INGRESSO` (com as cópias de evento, setor, assento, titular, o `preco_unitario`, o `codigo` e o `pdf_ref`), `EVENTO_PROCESSADO` e `ticket.issued` na `outbox` (US-34), e tem o `PdfStorage` que lê um PDF pelo `pdf_ref` sem regerá-lo (US-35). O `DefaultErrorHandler` da US-34 (3 retentativas e `<tópico>.DLT`, `MensagemInvalidaException` não retentável) vale para todo listener do serviço.
- **Contrato do `ticket.issued`** (mensageria, 5.5): uma mensagem por pedido, chave `pedidoId`, com `clienteNome`, `clienteEmail`, `valorTotal`, `emitidoEm` e `ingressos[]` (`ingressoId`, `itemPedidoId`, `setorId`, `assentoId`, `codigo`, `precoUnitario`); os valores foram acrescentados pela US-34 a pedido desta história (D6). Não traz nome, data e local do evento. A decisão 4 da mensageria define que o e-mail é disparado pela própria Emissão ao consumir `ticket.issued`, sem tópico de notificações. `emissao.ingressos.DLT` já é criado pelo `kafka-init`.
- **Modelo de dados:** `NOTIFICACAO` (seção 7) com `pedido_id`, `canal` (`EMAIL`), `destinatario`, `estado` (`PENDENTE`, `ENVIADA`, `FALHA`), `tentativas`, `ultimo_erro` e `enviada_em`; restrição única em (`pedido_id`, `canal`); "falha do servidor de e-mail não afeta a compra" pelo estado e pelas tentativas. A C4 já prevê o "Serviço de Despacho de Notificações" que isola as falhas do SMTP com esse contador.
- **Ambiente:** Mailpit `axllent/mailpit:v1.33` no Compose (SMTP na porta 1025, interface e API na 8025, aceita qualquer autenticação). A Emissão já recebe `SMTP_HOST=mailpit` e `SMTP_PORT=1025`, ainda como variáveis reservadas.

## Goals / Non-Goals

**Goals:**

- Comprador recebe um único e-mail por pedido, com os PDFs, mesmo que o servidor de e-mail fique fora do ar por um tempo.
- O SMTP nunca segura o consumo do Kafka nem a emissão dos ingressos.
- Cada cenário da spec coberto por teste, com um teste de integração contra Mailpit, Kafka e PostgreSQL reais.

**Non-Goals:**

- Outros canais, reenvio manual e alerta no painel (US-44).
- Garantia de "exatamente uma vez" na entrega do e-mail (D4).

## Decisions

### D1. Registrar no consumo, enviar num worker

O consumidor de `ticket.issued` só registra a notificação: numa transação, grava a mensagem em `EVENTO_PROCESSADO` e insere a `NOTIFICACAO` `PENDENTE` com `ON CONFLICT (pedido_id, canal) DO NOTHING`. Um worker agendado (`EnvioComprovanteWorker`) envia as pendentes cujo `proxima_tentativa_em` já passou.

Assim, um SMTP fora do ar não bloqueia a partição de `emissao.ingressos` nem manda mensagens válidas para a DLT, e o histórico das tentativas fica na tabela, como pede o critério "o envio é retentado e registrado".

*Alternativa descartada:* enviar o e-mail dentro do listener e contar com a retentativa do Kafka. Três retentativas em 7 s não cobrem um SMTP fora do ar por minutos, a mensagem acabaria na DLT, e as tentativas ficariam só nos logs.

### D2. Consumidor de ticket.issued

`TicketIssuedListener`, em `messaging`, no tópico `emissao.ingressos`, grupo `emissao`, com o mesmo `DefaultErrorHandler` da US-34. Lê o envelope, ignora outros `eventType`, recusa `schemaVersion` diferente de 1 e conteúdo sem `pedidoId` ou `clienteEmail` com `MensagemInvalidaException`, e chama `NotificacaoService.registrar(pedidoId, clienteEmail, eventId)`. O consumidor não depende dos ingressos da mensagem: o worker lê os ingressos do pedido da tabela `INGRESSO`, que já tem as cópias do evento que o `ticket.issued` não traz.

### D3. Esquema de NOTIFICACAO

`V5__notificacao.sql`: as colunas do modelo de dados mais `criada_em` e `proxima_tentativa_em`, `CHECK` em `canal` (`EMAIL`) e `estado`, restrição única (`pedido_id`, `canal`) e índice parcial em `proxima_tentativa_em` onde `estado = 'PENDENTE'`, para a varredura do worker.

*Ponto apontado:* o modelo de dados não tem `proxima_tentativa_em`. Sem ela, a espera crescente entre tentativas teria de ser recalculada a partir de `tentativas` e de um instante que a tabela também não guarda. A coluna é acrescentada e o diagrama do modelo é atualizado no mesmo PR, como o `setor_id` na US-34.

### D4. Worker de envio

A cada ciclo (`emissao.notificacao.intervalo`, padrão 5 s), o worker processa até 20 notificações, uma transação por notificação: trava uma pendente vencida com `FOR UPDATE SKIP LOCKED` (várias instâncias não enviam a mesma), lê os ingressos do pedido, lê os PDFs pelo `pdf_ref`, envia e grava o resultado. O `JavaMailSender` usa tempos limite de 5 s para conectar, ler e escrever, para que um SMTP travado não prenda a transação.

Entrega "pelo menos uma vez": se o serviço cair depois de o SMTP aceitar e antes do commit, a notificação continua `PENDENTE` e o e-mail é reenviado. É raro, e um e-mail repetido é melhor que nenhum; fica registrado como risco.

Um pedido sem `INGRESSO` (não deveria acontecer, porque o `ticket.issued` sai da mesma transação dos ingressos) conta como falha da tentativa, com o motivo em `ultimo_erro`.

### D5. E-mail com o Spring Mail

`spring-boot-starter-mail` com `JavaMailSender` configurado por `spring.mail.host=${SMTP_HOST}` e `spring.mail.port=${SMTP_PORT}`, sem autenticação nem TLS, que o Mailpit não exige. O adaptador `SmtpEmailSender` (pacote `mail`) monta uma `MimeMessage` multipart com o corpo em texto e em HTML (gerados em Java, com o HTML escapado) e um anexo `application/pdf` por ingresso, chamado `ingresso-<código>.pdf`. O remetente vem de `EMISSAO_EMAIL_REMETENTE` (padrão `EventFlow <ingressos@eventflow.local>`).

A montagem do conteúdo (assunto, texto, HTML, datas em `America/Sao_Paulo` e "Pista — sem assento marcado") fica numa classe de domínio, `Comprovante`, testável sem SMTP.

*Alternativa descartada:* um motor de templates (Thymeleaf). Um único e-mail curto não justifica a dependência.

### D6. Valores no comprovante

Decidido na revisão desta proposta: o comprovante mostra os valores pagos. A US-34 (ainda não mergeada) passou a gravar `INGRESSO.preco_unitario`, copiado do item do `order.paid`, e a levar `valorTotal` e `precoUnitario` no `ticket.issued`, como campos opcionais que não mudam a `schemaVersion`.

O comprovante lê os preços de `INGRESSO`, junto com as demais cópias, e o total é a soma dos preços dos ingressos do pedido; é o mesmo valor do `valorTotal` enquanto o pedido não tiver taxas, já que o preço de cada lugar vem do lote (US-20 e US-23). Os valores aparecem em reais, no formato brasileiro (`R$ 1.234,56`).

*Alternativa descartada:* gravar o `valorTotal` do `ticket.issued` na `NOTIFICACAO`. Exigiria mais uma coluna fora do modelo de dados só para repetir a soma.

### D7. Política de retentativa no domínio

`PoliticaRetentativa` (Java puro): máximo de tentativas (padrão 5) e espera inicial (padrão 1 min), dobrando a cada falha (1, 2, 4 e 8 minutos). `Notificacao.registrarFalha(erro, agora, politica)` incrementa `tentativas`, grava `ultimo_erro` (truncado em 1.000 caracteres) e define `proxima_tentativa_em` ou passa a `FALHA`; `Notificacao.registrarEnvio(agora)` passa a `ENVIADA`. Os valores vêm de `emissao.notificacao.max-tentativas` e `emissao.notificacao.espera-inicial`.

### D8. Configuração e testes

- `SMTP_HOST` e `SMTP_PORT` entram no `RequiredEnvironmentVariables`. O worker pode ser desligado com `emissao.notificacao.envio.enabled=false`, que o `ServiceTestSettings` passa aos ITs que não usam e-mail, junto com um SMTP qualquer.
- O IT novo sobe Mailpit (`axllent/mailpit:v1.33`), Kafka e PostgreSQL pelo Testcontainers e confere os e-mails pela API do Mailpit (`/api/v1/messages`, `/api/v1/message/{id}` e os anexos). A indisponibilidade do SMTP é simulada por um `EmailSender` de teste que falha as N primeiras vezes, como o armazenamento instável da US-34, para não depender de tempos limite de rede; a espera inicial do teste é de 200 ms.

## Risks / Trade-offs

- **E-mail repetido se o serviço cair entre o aceite do SMTP e o commit (D4).** → Raro; preferível a perder o e-mail.
- **Notificações em `FALHA` exigem ação manual.** → Registradas em log de erro e consultáveis na tabela; o alerta no painel fica para a US-44.
- **Anexos grandes num pedido com muitos lugares.** → A reserva da US-23 limita a 10 lugares por pedido; 10 PDFs de uma página cabem com folga num e-mail.
- **Total do comprovante calculado pela soma dos ingressos (D6).** → Igual ao `valorTotal` enquanto não houver taxas; se o Checkout criar taxas, o total passa a vir do `ticket.issued`.
