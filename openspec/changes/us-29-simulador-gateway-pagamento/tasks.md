# Tasks

US-29 · Simulador de gateway de pagamento. Comandos `./mvnw` em `services/simulador-pagamento/`.

## 1. Esqueleto do serviço

- [x] 1.1 Gerar o serviço com `scripts/new-service.sh simulador 8086` num diretório temporário, movê-lo para `services/simulador-pagamento/` e ajustar `artifactId`, `name`, `spring.application.name`, Dockerfile e `.env.example`; remover banco, Flyway, Testcontainers, Failsafe, `RequiredEnvironmentVariables`, `BaseServiceIT` e pacotes sem uso; ligar *virtual threads*; verificar com `./mvnw -q spotless:check checkstyle:check test-compile`
- [x] 1.2 Testar a subida sem variáveis, `/actuator/health` `UP`, `/actuator/env` `404` e os logs JSON com `service.name` `simulador-pagamento` (cenário "Subida sem variáveis") e manter o `ArchitectureTest`; verificar com `./mvnw test`

## 2. Domínio da simulação

- [x] 2.1 Implementar `Cenario`, `MotivoRecusa`, `ModoSimulacao`, `CartoesTeste` e `ConfiguracaoSimulador` (resolução do cenário pelo cartão ou pelo modo, limites dos atrasos) com testes unitários dos cenários de cartão e de modo forçado
- [x] 2.2 Implementar `DadosCobranca` (validação de `referencia`, `valor`, `numeroCartao`, `urlRetorno`, *hash* normalizado e final do cartão), `Cobranca`, `EstadoCobranca` e `NotificacaoPagamento` (conclusão única, notificação congelada, contagem de tentativas) com testes unitários; verificar `./mvnw verify` com o gate de 70% do `domain`

## 3. Casos de uso, idempotência e webhook

- [x] 3.1 Implementar as portas `CobrancaRepository`, `IdempotencyStore` e `WebhookSender`, os repositórios em memória e o `HttpWebhookSender` (timeout, `X-Webhook-Id`, `X-Webhook-Tentativa`, falha de conexão como não entregue) com testes unitários do armazenamento de idempotência e do envio contra um servidor HTTP local
- [x] 3.2 Implementar `ConfiguracaoService` (padrões do ambiente, `PUT` com campos omitidos, restauração) e `CobrancaService` + `WebhookDeliveryService` (idempotência com liberação da chave em erro, atraso síncrono, agendamento do webhook, novas tentativas, reenvio manual) com testes unitários

## 4. API HTTP

- [x] 4.1 Implementar `CobrancaController`, `ConfiguracaoController`, DTOs e `ApiExceptionHandler` (`400`, `404`, `409`, `422`, `500` com `codigo`)
- [x] 4.2 Cobrir com testes de ponta a ponta (aplicação em porta aleatória e um receptor de webhook HTTP local) todos os cenários da spec `simulador-pagamento`: criação, cartões, configuração, webhook, novas tentativas, reenvio, idempotência, consulta, reinício e logs sem o número do cartão; verificar `./mvnw verify`

## 5. Pipeline, Compose e documentação

- [ ] 5.1 Cadastrar `simulador-pagamento` em `scripts/ci-components.sh` (`domain: false`, `package`, `coverageGate`), no filtro do job `changes`, no gate de cobertura, no relatório de cobertura e no `bake-action` do *smoke test* do `ci.yml`, e na matriz do `release.yml`; aceitar `nome:pacote` em `scripts/coverage-report.sh` com caso novo em `scripts/coverage-report.test.sh`; verificar com `bash scripts/coverage-report.test.sh` e `scripts/ci-components.sh '["simulador-pagamento"]'`
- [ ] 5.2 Adicionar o serviço ao `docker-compose.yml` (porta 8086, variáveis `SIMULATOR_*`, sem `depends_on`), a variável reservada `PAGAMENTO_GATEWAY_URL` no Checkout e a verificação de saúde em `scripts/check-environment.sh`; verificar com `docker compose config` e subindo só o simulador num projeto próprio (`docker compose -p us29 up -d --wait simulador-pagamento`), com os `curl` do README, e derrubando esse projeto
- [ ] 5.3 Escrever `services/simulador-pagamento/README.md` com o contrato completo e exemplos `curl`, e atualizar `services/README.md`, `README.md` da raiz (portas), `docs/arquitetura-c4.md` (contrato resumido, conflitos do design D10 e estado atual) e `docs/pipeline-desenvolvimento.md`
- [ ] 5.4 Rodar `./mvnw verify` no serviço, `bash -n` nos scripts alterados e `openspec validate us-29-simulador-gateway-pagamento --strict`

## Workflow follow-up

- Arquivar a mudança com `/opsx:archive` na branch `feat/US-29-simulador-gateway-pagamento`, como último commit antes do PR.
- Abrir o PR para `develop` e acompanhar o `ci-ok`.
