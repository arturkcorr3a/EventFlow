# Tasks

## 1. Simulador: estorno e webhook assinado

- [x] 1.1 Tornar `PAGAMENTO_WEBHOOK_SECRET` obrigatória (mínimo 32 bytes) e assinar o corpo do webhook com HMAC-SHA256 em `X-Webhook-Assinatura`; ajustar `SimuladorStartupTest` (subida só com o segredo, subida sem ele falha) e conferir a assinatura no `WebhookReceiver`; verificar com `./mvnw test`
- [x] 1.2 Acrescentar o estado `ESTORNADO` à cobrança, a rota `POST /cobrancas/{transacaoId}/estornos` com `Idempotency-Key` (repetição, `422`, `409` `COBRANCA_NAO_ESTORNAVEL`, `404`) e o instante do estorno na consulta; testes de domínio e de API cobrindo os cenários do delta `simulador-pagamento`
- [x] 1.3 Atualizar o README e o `.env.example` do simulador; rodar `./mvnw -B spotless:check checkstyle:check verify` em `services/simulador-pagamento`

## 2. Inventário: confirmação pelo `pagoEm`

- [x] 2.1 `Reserva.confirmPaidAt(pagoEm)` e `EnvelopeParser` exigindo `pagoEm`; `ConfirmacaoPagamentoService` julgando pelo `pagoEm` (`ATIVA_VENCIDA` = pago depois do prazo); testes unitários de `Reserva`, do parser e do caso de uso
- [x] 2.2 `ConfirmacaoPagamentoIT`: pago no prazo e consumido depois do prazo confirma; pago depois do prazo é conflito `ATIVA_VENCIDA`; `order.paid` sem `pagoEm` vai à DLT
- [x] 2.3 Atualizar a seção "Confirmação do pagamento" do README do Inventário; rodar `./mvnw -B spotless:check checkstyle:check verify` em `services/inventario`

## 3. Checkout: domínio e dados do pagamento

- [x] 3.1 `EstadoPagamento`, `Pagamento` com suas transições, `MotivoTransicao.PAGAMENTO_FALHOU` e o prazo da aprovação em `Pedido.aplicar(motivo, agora, margem)` e `Pedido.prazoParaIniciarPagamento`; testes de domínio (`PagamentoTest`, `PedidoTest`, `EstadoPedidoTest`)
- [x] 3.2 `V6__pagamento.sql`, porta `PagamentoRepository` e `JdbcPagamentoRepository`; `BaseServiceIT` esperando V1 a V6

## 4. Checkout: gateway, início do pagamento e webhook

- [x] 4.1 Dependência `resilience4j-circuitbreaker`, porta `GatewayPagamento`, adaptador `gatewaypagamento/HttpGatewayPagamento` (timeouts, circuito, classificação das respostas, estorno) e `PagamentoConfig`/propriedades `eventflow.pagamento.*`; regra nova no `ArchitectureTest`; teste do adaptador contra servidor local
- [x] 4.2 `PagamentoService` (início em duas transações, falhas, consulta), `PagamentoController` (`POST /api/checkout/pedidos/{id}/pagamentos` com `Idempotency-Key`), códigos de erro no `ApiExceptionHandler` e `pagamentos` no `GET` do pedido; testes unitários do caso de uso
- [x] 4.3 `WebhookSignature`, `NotificacaoPagamentoService` e `WebhookPagamentoController` (`/internal/webhooks/pagamentos`, `permitAll` no `SecurityConfig`), `PAGAMENTO_WEBHOOK_SECRET` em `RequiredEnvironmentVariables`; testes unitários da assinatura e do caso de uso por estado
- [x] 4.4 `EstornoService`, `EstornoWorker` e o contador de estornos; teste unitário
- [x] 4.5 `PagamentoIT` cobrindo os cenários de `pagamento-pedido`, do delta de `pedido-estados` (`PAGAMENTO_FALHOU`, prazo da aprovação) e do delta de `idempotencia-checkout`; passar o segredo nos ITs existentes
- [x] 4.6 Atualizar o README e o `.env.example` do Checkout; rodar `./mvnw -B spotless:check checkstyle:check verify` em `services/checkout`

## 5. Gateway, ambiente e documentação

- [x] 5.1 Teste no API Gateway provando que `/internal/webhooks/pagamentos` não é roteado; rodar o gate do gateway
- [x] 5.2 `PAGAMENTO_WEBHOOK_SECRET` no `.env.example` da raiz e no `docker-compose.yml` (Checkout e simulador), `PAGAMENTO_WEBHOOK_URL` no Checkout; verificar com `docker compose --env-file .env.example config -q`
- [x] 5.3 Atualizar `docs/arquitetura-c4.md` (§3.3, §4, §5.3, §6.2, §8 decisão 5, §9), `docs/modelo-dados-conceitual.md` (§6, §6.1, §9.2, §9.3, §12 ponto 1, §13) e `docs/estrutura-mensageria-kafka.md` (§5.3)

## 6. Verificação integrada

- [ ] 6.1 `openspec validate us-30-pagar-pedido --strict` e, depois do arquivamento, `openspec validate` de cada spec tocada com `--type spec --strict`

## Workflow follow-up

- Arquivar a mudança com `/opsx:archive` na própria branch, como último commit antes do PR.
- Abrir o PR para `develop` (`feat: US-30 pagar o pedido`) e acompanhar o `ci-ok`.
