# Tasks

Os grupos correspondem aos itens do checklist do cartão da US-36 no Trello: grupo 2 ao US-36.1 e ao US-36.4 (consumidor e deduplicação), grupo 3 ao US-36.1 e ao US-36.2 (modelo de e-mail e envio por SMTP) e grupo 4 ao US-36.3 (registro e retentativa). As decisões citadas (D1 a D8) estão em `design.md`. Comandos Maven rodam em `services/emissao`.

## 1. Esquema, domínio e configuração

- [ ] 1.1 Criar `V5__notificacao.sql` (D3). Verificar com o `BaseServiceIT` (histórico do Flyway com as versões 1 a 5)
- [x] 1.2 Implementar no `domain` `Notificacao` (`registrarEnvio`, `registrarFalha`), `EstadoNotificacao`, `PoliticaRetentativa` (D7) e `Comprovante` (assunto, texto e HTML escapado, preços e total em reais, D5, D6). Verificar com `NotificacaoTest` (envio; falha com espera de 1, 2, 4 e 8 minutos; `FALHA` na quinta; erro truncado; enviada ou em falha não muda mais) e `ComprovanteTest` (assunto, campos, datas em Brasília, pista, preços e total em `R$ 1.234,56`, HTML escapado)
- [x] 1.3 Acrescentar `spring-boot-starter-mail` ao `pom.xml`, `SMTP_HOST` e `SMTP_PORT` ao `RequiredEnvironmentVariables` e ao `application.yaml` (com os tempos limite de 5 s, o remetente e a política de retentativa), e o SMTP e o worker desligado ao `ServiceTestSettings` (D8). Verificar com `RequiredEnvironmentVariablesTest` (cita `SMTP_HOST` e `SMTP_PORT`)

## 2. Registro da notificação (US-36.1 e US-36.4)

- [ ] 2.1 Criar a porta e o repositório JDBC de `NOTIFICACAO` (registrar com `ON CONFLICT DO NOTHING`, travar a próxima pendente vencida com `SKIP LOCKED`, gravar o resultado) e a leitura dos ingressos do pedido em `INGRESSO` (D3, D4)
- [x] 2.2 Implementar `NotificacaoService.registrar` (D1): `EVENTO_PROCESSADO` e `NOTIFICACAO` `PENDENTE` numa transação; mensagem repetida e pedido com notificação sem efeito. Verificar com `NotificacaoServiceTest`
- [x] 2.3 Implementar o consumidor `TicketIssuedListener` (D2). Verificar com `TicketIssuedListenerTest` (envelope válido, outro tipo ignorado, JSON inválido, versão desconhecida, sem `pedidoId`, sem `clienteEmail`)

## 3. E-mail do comprovante (US-36.1 e US-36.2)

- [x] 3.1 Criar a porta `EmailSender` e o adaptador `SmtpEmailSender` com o `JavaMailSender` (multipart, texto e HTML, um anexo `application/pdf` por ingresso, D5)
- [x] 3.2 Implementar `EnvioComprovanteService.enviarProxima` (D4): trava uma pendente vencida, lê os ingressos e os PDFs, envia e registra envio ou falha pela política. Verificar com `EnvioComprovanteServiceTest` (Mockito): envio com os anexos certos; falha do SMTP registra a tentativa sem lançar; pedido sem ingressos conta como falha; nada pendente não envia

## 4. Worker e retentativa (US-36.3)

- [x] 4.1 Criar o worker `EnvioComprovanteWorker` (até 20 por ciclo, intervalo configurável, desligável) (D4, D8)

## 5. Teste de integração

- [ ] 5.1 Criar o `NotificacaoComprovanteIT` com Mailpit, Kafka e PostgreSQL pelo Testcontainers e um `EmailSender` que falha sob controle do teste (D8): `order.paid` de dois itens leva a um e-mail no Mailpit com o assunto, os códigos, "Pista — sem assento marcado", os preços, o total e dois anexos PDF iguais aos arquivos; notificação `ENVIADA` com `tentativas` 1; `ticket.issued` repetido e republicado não geram segundo e-mail; SMTP falhando uma vez leva a `PENDENTE` com `ultimo_erro` e depois `ENVIADA` com `tentativas` 2; falhando sempre leva a `FALHA` e para; com o SMTP falhando, os ingressos são emitidos e o `ticket.issued` é publicado; `ticket.issued` sem `clienteEmail` vai para `emissao.ingressos.DLT`. Verificar com `./mvnw verify -Dit.test=NotificacaoComprovanteIT`

## 6. Documentação e verificação

- [x] 6.1 Documentar em `services/emissao/README.md` o registro e o envio do comprovante, a retentativa, a variável `EMISSAO_EMAIL_REMETENTE`, `SMTP_HOST` e `SMTP_PORT` obrigatórias, os valores no comprovante (D6) e como ver o e-mail no Mailpit (`http://localhost:8025`). Verificar relendo a seção
- [x] 6.2 Atualizar só as linhas da US-36 em `docs/estrutura-mensageria-kafka.md` (estado atual), `docs/modelo-dados-conceitual.md` (`proxima_tentativa_em` e `criada_em` em `NOTIFICACAO`, estado atual) e `docs/arquitetura-c4.md` (estado atual), apontando a coluna nova (D3). Verificar relendo as seções
- [ ] 6.3 Rodar `./mvnw -B spotless:check checkstyle:check verify` completo (cobertura do `domain` ≥ 70%) e `openspec validate us-36-envio-comprovante-email --strict`

## Workflow follow-up

- Atualizar a branch com a `develop` depois do merge da US-34.
- Arquivar a mudança (`/opsx:archive`) na própria branch, antes do PR, num commit próprio.
- Abrir o PR para `develop` com o título `feat: US-36 enviar o comprovante por e-mail` e acompanhar o `ci-ok`.
- Marcar os itens US-36.1 a US-36.4 no cartão do Trello, aplicar a etiqueta "Em revisão" e registrar o link do PR.
