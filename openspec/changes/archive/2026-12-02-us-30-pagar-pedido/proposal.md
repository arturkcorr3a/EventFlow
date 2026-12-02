# Proposal

## Why

A US-30 (Pagar o pedido, épico E5, Must, 8 SP, R1) fecha a compra: como Cliente, quero pagar meu pedido reservado, para garantir os ingressos. Hoje o pedido nasce `RESERVADO` (US-27, US-28), a máquina de estados já tem os motivos de pagamento, o simulador de gateway (US-29) recebe cobranças e devolve o resultado por webhook, e o Inventário já confirma a venda ao consumir `order.paid` (US-32). Falta a rota que inicia o pagamento, o adaptador do gateway com tolerância a falhas, o webhook que aplica o resultado e a compensação da corrida entre pagamento aprovado e reserva expirada, que a US-32 deixou só detectada.

Critérios de aceitação da história:

1. Iniciar o pagamento move o pedido a Aguardando; a aprovação move a Pago, confirma a venda dos assentos e publica `order.paid`.
2. Uma recusa devolve o pedido a Reservado e permite nova tentativa dentro dos 10 minutos.
3. Falha ou lentidão do gateway não trava a requisição: há timeout, circuit breaker e o resultado chega pelo webhook.
4. O webhook é processado de forma idempotente.

O usuário delegou ao orquestrador as decisões de produto e arquitetura desta história, com a condição de que fiquem documentadas; elas estão no `design.md` (D1 a D9, com as alternativas descartadas) e são resumidas abaixo.

## What Changes

- **Checkout — início do pagamento:** `POST /api/checkout/pedidos/{pedidoId}/pagamentos` com `{ "numeroCartao" }` e `Idempotency-Key` (operação `PAGAR_PEDIDO`). Só o dono, só pedido `RESERVADO` e só até `expiraEm − 60 s` (margem configurável). Cria um `PAGAMENTO` `PENDENTE`, leva o pedido a `AGUARDANDO` e chama o gateway fora da transação, com `Idempotency-Key` igual ao id do pagamento, timeout e circuit breaker. Resposta `202` com o pagamento.
- **Checkout — falhas do gateway:** circuito aberto recusa com `503` antes de qualquer transição; erro do gateway (`5xx`, recusa da requisição, conexão impossível) grava o pagamento em `FALHA`, devolve o pedido a `RESERVADO` com o motivo novo `PAGAMENTO_FALHOU` e responde `502`/`503` com a chave liberada; timeout mantém o pedido `AGUARDANDO`, responde `202` e espera o webhook.
- **Checkout — webhook:** `POST /internal/webhooks/pagamentos`, fora de `/api/**` (não passa pelo API Gateway), sem JWT e autenticado por HMAC-SHA256 do corpo (`X-Webhook-Assinatura`). Idempotente pelo `webhookId` em `evento_processado`. Aprovação no prazo (`≤ expiraEm − 10 s`) leva o pedido a `PAGO` e grava `order.paid`; recusa no prazo devolve a `RESERVADO`.
- **Checkout — compensação (estorno):** aprovação tardia, de pedido já `EXPIRADO` ou de pagamento já abandonado (`FALHA`) é rejeitada e registrada no histórico, e o pagamento vai a `ESTORNO_PENDENTE`; um worker agendado pede o estorno ao gateway até conseguir e grava `ESTORNADO`. Métrica de estornos.
- **Checkout — dados:** migração `V6__pagamento.sql` (tabela `pagamento` com os estados de estorno e as restrições "um `PENDENTE`" e "um `APROVADO`" por pedido); `GET /api/checkout/pedidos/{id}` passa a listar as tentativas de pagamento.
- **Simulador de pagamento:** rota nova `POST /api/simulador-pagamento/cobrancas/{transacaoId}/estornos` com `Idempotency-Key`; webhook assinado com HMAC-SHA256; **BREAKING (ambiente)** a variável `PAGAMENTO_WEBHOOK_SECRET` passa a ser obrigatória no simulador e no Checkout.
- **Inventário:** o consumidor de `order.paid` passa a julgar o prazo pelo `pagoEm` do evento (reserva `ATIVA` e `pagoEm` antes de `expiraEm`), em vez do instante do consumo. O rótulo `ATIVA_VENCIDA` da métrica de conflito passa a significar pagamento feito depois do prazo.
- **Ambiente e documentação:** `.env.example`, `docker-compose.yml`, READMEs do Checkout, do simulador e do Inventário, `docs/arquitetura-c4.md` (§3.3, §4, §5.3, §6.2, §8, §9), `docs/modelo-dados-conceitual.md` (§6, §6.1, §9, §12, §13) e `docs/estrutura-mensageria-kafka.md` (§5.3).

Fora do escopo: tela de checkout na SPA e geração da `Idempotency-Key` por tentativa; painel e alerta das métricas de conflito e de estorno (US-44); limpeza de `evento_processado`; evento de volta do Inventário ao Checkout quando o `order.paid` chega com a reserva já liberada (fica como risco residual de operação manual).

## Capabilities

### New Capabilities

- `pagamento-pedido`: início do pagamento de um pedido reservado, integração com o gateway (timeout, circuit breaker, falhas), webhook autenticado e idempotente com o resultado, prazos de início e de aprovação e estorno da aprovação tardia.

### Modified Capabilities

- `pedido-estados`: motivo novo `PAGAMENTO_FALHOU` (`AGUARDANDO` → `RESERVADO`, só antes de `expiraEm`) e prazo da aprovação (`PAGAMENTO_APROVADO` só até `expiraEm` menos a margem de confirmação).
- `idempotencia-checkout`: a rota de pagamento passa a exigir a chave; a conclusão da chave do pagamento acontece na transação que grava o resultado síncrono do gateway.
- `consistencia-pedido`: o Inventário confirma a reserva pelo `pagoEm` do evento, e o conflito `ATIVA_VENCIDA` passa a significar pagamento depois do prazo.
- `reserva-assentos`: a confirmação de pagamento de uma reserva ainda `ATIVA` é julgada pelo instante do pagamento, não pelo da chegada da confirmação.
- `simulador-pagamento`: estorno de cobrança aprovada, assinatura HMAC do webhook e segredo obrigatório na subida.
- `autorizacao-rbac`: a rota interna de webhook do Checkout aceita chamada sem token, autenticada pela assinatura.

## Impact

- **Checkout:** `domain` (`Pagamento`, `EstadoPagamento`, `MotivoTransicao.PAGAMENTO_FALHOU`, prazos em `Pedido`); `application` (casos de uso de pagamento, webhook e estorno, portas do gateway e do repositório de pagamentos, verificação da assinatura); pacote adaptador novo `gatewaypagamento` (cliente HTTP com Resilience4j); `api` (rota de pagamento e controlador do webhook); `persistence` (`JdbcPagamentoRepository`); `workers` (estorno); `config` (`SecurityConfig`, propriedades `eventflow.pagamento.*`, variável obrigatória). Dependência nova: `io.github.resilience4j:resilience4j-circuitbreaker`. `V6__pagamento.sql`; `BaseServiceIT` passa a esperar V1 a V6; ITs existentes recebem `PAGAMENTO_WEBHOOK_SECRET`.
- **Simulador:** controlador e serviço de estorno, estado `ESTORNADA` da cobrança, assinatura no `HttpWebhookSender`, propriedade obrigatória.
- **Inventário:** `ConfirmacaoPagamentoService`, `Reserva` (confirmação pelo instante do pagamento) e `EnvelopeParser` (`pagoEm`); sem migração.
- **Ambiente:** `PAGAMENTO_WEBHOOK_SECRET` no `.env.example` da raiz e no `docker-compose.yml` (Checkout e simulador); `PAGAMENTO_WEBHOOK_URL` no Checkout.
- **Kafka:** nenhum tópico novo; `order.status-changed` ganha o `motivo` `PAGAMENTO_FALHOU`.
