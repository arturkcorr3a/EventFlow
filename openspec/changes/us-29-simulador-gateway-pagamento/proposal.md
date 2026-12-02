# Proposal

## Why

A US-29 (Épico E5 · Checkout e pagamento) pede um gateway de pagamento simulado e configurável, para que o grupo teste aprovação, recusa, lentidão e falha sem depender de um banco real. A arquitetura C4 (seção 3.2) já prevê o **Gateway Bancário / Financeiro** como sistema externo simulado, que recebe cobranças do Checkout e devolve o resultado por webhook com o `gateway_transacao_id`, mas nada disso existe ainda. A US-30 (integração do Checkout com o pagamento, com timeout e circuit breaker) depende deste contrato.

Critérios de aceitação da história:

1. Responde aprovado, recusado, atraso ou erro conforme o cartão de teste ou uma configuração.
2. Confirma o resultado de forma assíncrona por webhook, podendo repetir o mesmo webhook.
3. Também respeita `Idempotency-Key`.

## What Changes

- **Novo serviço `services/simulador-pagamento/`** (pacote `br.pucrs.eventflow.simulador`, porta 8086), gerado a partir de `services/_template/` e adaptado: sem banco, sem Flyway, sem JWT do Keycloak e sem rota no API Gateway. O estado (cobranças, chaves de idempotência e configuração) fica em memória.
- **Criação de cobrança** em `POST /api/simulador-pagamento/cobrancas` com `Idempotency-Key` obrigatório, respondendo `202 Accepted` com o `transacaoId` (o `gateway_transacao_id` do modelo de dados) e o estado `PENDENTE`.
- **Resultado por cartão de teste ou por configuração**: cartões fixos para aprovado, recusado (dois motivos), atraso e erro; um modo configurável (`GET`/`PUT`/`DELETE /api/simulador-pagamento/configuracao` e variáveis de ambiente) força o resultado para qualquer cartão e ajusta os tempos de atraso, para a US-30 testar timeout e circuit breaker.
- **Webhook assíncrono** para a `urlRetorno` informada na cobrança, com `webhookId` estável e corpo idêntico entre repetições, nova tentativa automática quando o destino falha e reenvio manual em `POST /api/simulador-pagamento/cobrancas/{transacaoId}/webhook/reenvios`.
- **Idempotência**: mesma chave e mesmo corpo devolvem a resposta original sem criar outra cobrança nem outro webhook; corpo diferente dá `422`; chave ainda em processamento dá `409`; erro simulado não fica gravado na chave.
- **Consulta** em `GET /api/simulador-pagamento/cobrancas/{transacaoId}`, com o estado e as entregas do webhook.
- **Pipeline e ambiente**: cadastro do componente em `scripts/ci-components.sh`, nos filtros do `ci.yml`, no *smoke test* e na matriz do `release.yml`; gate de cobertura do pacote `domain` também para o simulador; relatório de cobertura aceitando pacote Java diferente do nome do componente; serviço no `docker-compose.yml` (healthcheck do Dockerfile, sem dependências de subida) e verificação de saúde no `scripts/check-environment.sh`.
- **Documentos**: README do serviço com o contrato completo, `services/README.md`, `README.md` da raiz (portas), `docs/arquitetura-c4.md` (contrato resumido, divergências e estado atual) e `docs/pipeline-desenvolvimento.md`.

Fora do escopo: o adaptador do gateway, o controlador de webhook, a entidade `PAGAMENTO`, timeout e circuit breaker no Checkout (US-30); estorno junto ao gateway (decisão 5 da seção 8 da arquitetura, ainda sem história); assinatura do webhook; métricas Prometheus do simulador.

## Capabilities

### New Capabilities

- `simulador-pagamento`: gateway de pagamento simulado, com criação de cobrança idempotente, resultado por cartão de teste ou configuração, webhook assíncrono repetível e consulta da cobrança.

### Modified Capabilities

- `ambiente-local`: o ambiente completo passa a incluir o simulador de pagamento, acessível pelo host, sem dependências de subida e sem que outro serviço dependa dele para subir.
- `pipeline-ci`: o simulador é um componente da matriz, fica fora do estágio de testes de integração com contêineres (como o gateway) e passa pelo gate de cobertura do pacote `domain`.

## Impact

- **Código novo:** `services/simulador-pagamento/` (Spring Boot Web MVC e Actuator, sem dependências de banco).
- **Pipeline:** `scripts/ci-components.sh`, `scripts/coverage-report.sh` (e o seu teste), `.github/workflows/ci.yml` e `.github/workflows/release.yml`.
- **Ambiente:** `docker-compose.yml` (serviço `simulador-pagamento` na porta 8086 e variável reservada `PAGAMENTO_GATEWAY_URL` no Checkout para a US-30) e `scripts/check-environment.sh`.
- **Serviço `checkout`:** nenhum arquivo em `services/checkout/` muda; a US-30 consome o contrato documentado aqui.
