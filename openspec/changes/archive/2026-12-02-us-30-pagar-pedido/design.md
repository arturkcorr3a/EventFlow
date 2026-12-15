# Design

## Context

Motivação, critérios de aceitação e o resumo das mudanças estão em `proposal.md`; os requisitos, em `specs/pagamento-pedido/spec.md` e nos deltas de `pedido-estados`, `idempotencia-checkout`, `consistencia-pedido`, `reserva-assentos`, `simulador-pagamento` e `autorizacao-rbac`.

Estado atual relevante (develop em `1a5ca5c`):

- **Checkout.** `PedidoService.transicionar(pedidoId, motivo)` (US-27) trava o pedido (`FOR UPDATE`), aplica o motivo, grava o histórico (aceito ou rejeitado) e, se aceito, a mensagem na outbox; é `@Transactional` e entra na transação de quem chama. `MotivoTransicao` já tem `PAGAMENTO_INICIADO`, `PAGAMENTO_APROVADO` e `PAGAMENTO_RECUSADO` (este só antes de `expiraEm`). O componente de idempotência da US-28 (`IdempotentRequests` + `IdempotencyService` + `IdempotentCompletion`) já prevê a operação `PAGAR_PEDIDO` e pede que a conclusão aconteça dentro da transação do efeito. `evento_processado` (US-32, `V5`) existe com `(consumidor, evento_id)` como chave. O `SecurityConfig` exige JWT em tudo, menos o Actuator. `PAGAMENTO_GATEWAY_URL` já é passada pelo Compose, sem uso.
- **Simulador (US-29).** Cobrança com `Idempotency-Key` (estado em memória), resultado por cartão ou modo, webhook com `webhookId` estável e corpo congelado, repetição automática e manual. Sem estorno e sem assinatura (design D10 da US-29, conflitos 2 e 4).
- **Inventário (US-32).** `ConfirmacaoPagamentoService` confirma a reserva se `reserva.isOpen(agora do consumo)`; senão registra conflito (`WARN` + `eventflow_reserva_pagamento_conflito_total{estado}`), com `ATIVA_VENCIDA` para reserva ativa vencida. O worker de expiração libera os assentos logo depois de `expira_em` (a cada 1 s no Compose).
- **Borda.** O API Gateway só roteia `/api/**` e `/ws/**`. A porta 8083 do Checkout também é publicada no host pelo Compose.
- **Stack.** Spring Boot 4.1 (Spring Framework 7), sem Resilience4j nem Spring Cloud Circuit Breaker no Checkout.

## Goals / Non-Goals

**Goals:**

- Nenhuma requisição de pagamento fica presa ao gateway: timeout curto, circuito que recusa rápido e resultado sempre pelo webhook.
- Nenhum assento vendido duas vezes por causa da corrida pagamento × expiração, e nenhum cliente cobrado sem ingresso sem que o sistema tente devolver o dinheiro.
- Reaproveitar a máquina de estados (US-27), a idempotência HTTP (US-28), o simulador (US-29), a outbox (US-31) e `evento_processado` (US-32), sem duplicar regra.

**Non-Goals:**

- Tela de pagamento na SPA (próxima história do E5).
- Evento de volta do Inventário ao Checkout quando a venda não acontece (risco residual de D1.3).
- Painel e alerta das métricas de conflito e de estorno (US-44); limpeza de `evento_processado`.
- Reconciliação de tentativas `PENDENTE` órfãs (instância que caiu entre a gravação e a chamada ao gateway): a expiração da reserva encerra o pedido.

## Decisions

As decisões D1 a D9 foram tomadas pelo orquestrador a pedido do usuário, que delegou a escolha com a condição de que fosse documentada. As decisões D10 em diante detalham pontos que o arquivo de decisões deixou a critério da implementação.

### D1. Corrida pagamento × expiração: prevenir e, se escapar, estornar

Três camadas, da mais comum à residual:

1. **Prevenção no início.** O pagamento só começa com o pedido `RESERVADO` e `agora < expiraEm − margemInicio` (60 s, `eventflow.pagamento.margem-inicio`). Fora disso, `409` com código próprio (`PRAZO_PAGAMENTO_ENCERRADO`, `PAGAMENTO_EM_ANDAMENTO` ou `PEDIDO_ENCERRADO`) e nenhuma transição: a checagem acontece antes de aplicar o motivo, então não grava linha rejeitada. A margem dá tempo para o gateway responder e o webhook chegar antes do prazo.
2. **Prazo na aprovação.** O webhook `APROVADO` só leva o pedido a `PAGO` se `agora ≤ expiraEm − margemConfirmacao` (10 s, `eventflow.pagamento.margem-confirmacao`), para o `order.paid` chegar ao Inventário antes de o worker de expiração liberar os assentos. A regra fica no domínio (`Pedido.aplicar` com margem, delta de `pedido-estados`). Aprovação tardia: a transição é rejeitada e gravada (`aceita = false`), o pedido segue até `EXPIRADO` pelo `reservation.expired` e a tentativa vai a `ESTORNO_PENDENTE` (D3). Mesma regra quando o pedido já está `EXPIRADO`.
3. **Residual (detecção).** Se ainda assim o Inventário receber `order.paid` com a reserva já liberada (Kafka ou relay parados por mais que a margem), vale o que a US-32 fez: não vende de novo, `WARN` e métrica. Não há evento de volta ao Checkout nesta história; o caso exige operação manual (estorno pelo simulador) e fica em "Risks".

*Alternativa descartada:* confirmar a reserva no Inventário antes de cobrar (chamada síncrona do Checkout ao Inventário e desfazer a confirmação na recusa). Acopla os dois serviços no caminho do pagamento, deixa o pagamento indisponível quando o Inventário cai e exige um estado novo de reserva ("em pagamento") com a sua própria expiração.

*Alternativa descartada:* só estornar, sem margens. Funciona, mas transforma em estorno toda aprovação perto do prazo, inclusive as que ainda caberiam; as margens tornam o estorno a exceção.

### D2. Inventário confere o prazo pelo `pagoEm`

O consumidor de `order.paid` confirma se a reserva está `ATIVA` e o `pagoEm` do evento é anterior a `expiraEm` (`Reserva.confirmPaidAt(pagoEm)`), em vez de usar o instante do consumo. Elimina o conflito para pagamentos feitos no prazo e entregues com atraso pequeno (relay a cada 1 s, consumidor e worker a cada 1 s). O valor `ATIVA_VENCIDA` da métrica continua com esse rótulo, por compatibilidade com o painel, e passa a significar "reserva ainda ativa, pagamento feito depois do prazo". O payload de `order.paid` já tinha `pagoEm` (`PedidoEventPayload`); o parser passa a exigi-lo (sem ele, DLT, como os outros campos obrigatórios).

Detalhe de fronteira: "anterior a" (`pagoEm < expiraEm`), a mesma regra de `isOpen`, em vez do `≤` do arquivo de decisões. Com a margem de 10 s do D1.2, o `pagoEm` de um pedido pago nunca chega perto de `expiraEm`, então a diferença não tem efeito prático e mantém uma única definição de "reserva aberta" no Inventário.

Isso muda requisitos existentes (deltas de `consistencia-pedido` e de `reserva-assentos`, cenário "Pagamento depois do prazo, antes do worker"), como o design D5 da US-32 já apontava como insumo desta história. Nenhuma migração no Inventário.

*Alternativa descartada:* manter o instante do consumo (US-32). Gera conflito e estorno manual para pagamentos legítimos sempre que o relay atrasa um pouco.

### D3. Estorno no simulador e estorno durável no Checkout

- **Simulador:** `POST /api/simulador-pagamento/cobrancas/{transacaoId}/estornos` com `Idempotency-Key` (mesma semântica da criação: repetição devolve a resposta original com `Idempotent-Replayed`, `422` para a mesma chave em outra cobrança, `409` enquanto em processamento, erro não gravado), só para cobrança `APROVADO`; resposta síncrona `200` com o estado `ESTORNADO` (ver D10) e `estornadaEm`; sem webhook de estorno. Outra situação: `409` `COBRANCA_NAO_ESTORNAVEL`; inexistente, `404`.
- **Checkout:** na mesma transação que grava a aprovação rejeitada, a tentativa vai a `ESTORNO_PENDENTE`. O worker `EstornoWorker` (a cada `eventflow.pagamento.estorno.interval-ms`, 10 s) lê até 20 tentativas `ESTORNO_PENDENTE`, pede o estorno com a chave estável `estorno-<id da tentativa>` e grava `ESTORNADO` (com `estornado_em`) num `UPDATE ... WHERE estado = 'ESTORNO_PENDENTE'`. Falha do gateway: `WARN` e nova tentativa no ciclo seguinte. O contador `eventflow.pagamento.estorno` (`eventflow_pagamento_estorno_total{resultado=solicitado|concluido|falha}`) mostra estornos pedidos, concluídos e falhas.
- O worker não trava as linhas durante a chamada HTTP: duas instâncias podem pedir o mesmo estorno ao mesmo tempo, e a chave estável faz o gateway responder uma vez e repetir a resposta para a outra.

*Alternativa descartada:* estornar na própria thread do webhook. Uma falha do gateway naquele momento perderia o estorno (o webhook já teria sido respondido) ou faria o webhook falhar e repetir, misturando duas responsabilidades.

### D4. Webhook pela rede interna, fora de `/api/**`

Caminho `POST /internal/webhooks/pagamentos` no Checkout, chamado pelo simulador direto na rede do Compose (`urlRetorno = http://checkout:8083/internal/webhooks/pagamentos`, variável `PAGAMENTO_WEBHOOK_URL`). O API Gateway só roteia `/api/**` e `/ws/**`, então o caminho não é exposto pela borda (teste no gateway). No `SecurityConfig` a rota é `permitAll` (autenticação pela assinatura, D5); as demais continuam exigindo JWT. A spec `autorizacao-rbac` ganha a rota na lista de rotas sem token. O C4 (§4, §5.3 e §6.2) passa a mostrar o simulador chamando o Checkout direto.

*Alternativa descartada:* `/api/checkout/webhooks/pagamentos` pelo API Gateway, como os diagramas mostravam. Expõe na internet uma rota sem JWT e obriga a abrir uma exceção na borda; o gateway de verdade chamaria por um endereço público, mas o simulador está na mesma rede.

### D5. Autenticação do webhook: HMAC-SHA256 do corpo

O simulador assina os bytes exatos do corpo com `PAGAMENTO_WEBHOOK_SECRET` (mínimo 32 bytes) e envia `X-Webhook-Assinatura: sha256=<hex>`. O Checkout lê o corpo como bytes (`@RequestBody byte[]`), recalcula e compara em tempo constante (`MessageDigest.isEqual`); assinatura ausente, malformada ou diferente → `401`, sem efeito e sem gravar nada. A repetição de um webhook válido é tratada pelo `webhookId` (D6), por isso não há carimbo de tempo na assinatura. A variável é obrigatória nos dois serviços (`RequiredEnvironmentVariables` no Checkout; validação da propriedade no simulador) e o tamanho é verificado na subida. O `.env.example` da raiz e o `docker-compose.yml` levam um valor de desenvolvimento.

*Alternativa descartada:* token fixo em cabeçalho (`Authorization: Bearer <segredo>`). Mais simples, mas não protege a integridade do corpo e vaza o segredo em qualquer log de cabeçalho.

### D6. Webhook idempotente

O `webhookId` é gravado em `evento_processado` (`consumidor = 'checkout'`, `origem = 'webhook'`) na mesma transação que atualiza a tentativa e o pedido; repetição → `200` sem efeito. A tentativa é localizada pela `referencia` (o id da tentativa, enviado na cobrança) ou, se ela não for um id conhecido, pelo `transacaoId`. Ordem de travas igual à do início: pedido (`FOR UPDATE`), depois tentativa (`FOR UPDATE`). Uma tentativa desconhecida é registrada e respondida com `200` e `WARN`: a assinatura prova que veio do gateway, e repetir não mudaria nada.

Efeito por estado da tentativa:

| Webhook | Tentativa | Efeito |
|---|---|---|
| `APROVADO` | `PENDENTE` | `PAGAMENTO_APROVADO` com a margem de D1.2; aceito → tentativa `APROVADO`; rejeitado → `ESTORNO_PENDENTE` |
| `APROVADO` | `FALHA` | `ESTORNO_PENDENTE`, pedido intocado (a cobrança que o Checkout deu por perdida foi feita; ver D8) |
| `RECUSADO` | `PENDENTE` | tentativa `RECUSADO` com o motivo; `PAGAMENTO_RECUSADO` (aceito antes de `expiraEm`, senão rejeitado e gravado) |
| qualquer | demais estados | nenhum efeito, `WARN` (resultado já aplicado por outro webhook) |

### D7. `Idempotency-Key` do pagamento: concluída com a resposta síncrona do gateway

Resolve a divergência entre a C4 §6.2 (conclusão depois da resposta do gateway) e o modelo §9.3. Operação `PAGAR_PEDIDO`, e o hash inclui o `pedidoId` do caminho e o corpo, como o README do Checkout já previa. A chave **não** espera o webhook.

Ajuste em relação ao arquivo de decisões, que pedia a conclusão na transação que grava a tentativa e move o pedido a `AGUARDANDO`: aqui ela é concluída na **segunda** transação, a que grava a resposta síncrona do gateway (cobrança aceita ou timeout). Motivo: com a conclusão na primeira transação, um erro `5xx` do gateway deixaria gravada uma resposta `202` com a tentativa `PENDENTE`, e a repetição do cliente receberia esse `202` falso em vez de poder tentar de novo, o que contradiz a liberação da chave pedida no D8. A conclusão continua na mesma transação de um efeito (a tentativa com o `transacaoId`), como a spec `idempotencia-checkout` exige, e o `202` só é gravado quando é verdade. Repetição devolve o mesmo `202`; nova tentativa depois de recusa usa chave nova e cria outra tentativa.

### D8. Fluxo do início e falhas do gateway

Rota `POST /api/checkout/pedidos/{pedidoId}/pagamentos`, corpo `{ "numeroCartao" }` (12 a 19 dígitos, a regra do simulador), só o dono (outro cliente → `404`). Ordem:

1. Borda: token (`401`), chave (`400`), corpo (`400`), reserva da chave (`409`/`422`/repetição).
2. Leitura do pedido sem trava: dono, estado e prazo (`404`/`409`), para não responder `503` a quem nem poderia pagar.
3. Circuito aberto → `503` `GATEWAY_PAGAMENTO_INDISPONIVEL`, antes de qualquer transição; a chave é liberada.
4. **Transação 1:** trava o pedido, repete as checagens do passo 2, grava a tentativa `PENDENTE` e aplica `PAGAMENTO_INICIADO` (histórico + `order.status-changed`).
5. Chamada ao gateway fora de transação, `Idempotency-Key` = id da tentativa, connect timeout de 1 s e read timeout de 3 s (`eventflow.pagamento.gateway.*`).
6. **Transação 2:** trava pedido e tentativa e aplica o resultado síncrono:
   - **Aceita (`202`):** grava o `transacaoId`; conclui a chave com `202`.
   - **Timeout:** nada muda (tentativa `PENDENTE`, pedido `AGUARDANDO`); conclui a chave com `202`. O resultado chega pelo webhook; se nunca vier, a expiração da reserva (US-32) encerra o pedido e um webhook tardio cai no estorno.
   - **Erro definitivo** (`5xx` ou `4xx` do gateway) ou **não enviada** (conexão recusada, connect timeout, circuito que abriu entre os passos 3 e 5): tentativa `FALHA` e pedido `AGUARDANDO`→`RESERVADO` com o motivo novo `PAGAMENTO_FALHOU` (mesma aresta e mesma regra de prazo da recusa). Depois do commit, `502` `PAGAMENTO_FALHOU` (ou `503` `GATEWAY_PAGAMENTO_INDISPONIVEL` quando não foi enviada), com a chave liberada para nova tentativa.
   - Se um webhook já tiver decidido a tentativa (corrida improvável com a resposta), a transação 2 não a muda e conclui a chave com `202` e o estado atual.

`PAGAMENTO_FALHOU` é um motivo novo, e não `PAGAMENTO_RECUSADO`, para o histórico e o `order.status-changed` distinguirem "o banco recusou o cartão" de "o gateway falhou" (a SPA mostra mensagens diferentes). `historico_pedido.motivo` é `text` sem `CHECK`; sem migração para isso.

*Alternativa descartada:* manter o pedido `AGUARDANDO` também no erro `5xx` e esperar a expiração. Trava o cliente por até 10 minutos por uma falha que o simulador garante não ter cobrado nada.

### D9. Modelo de dados

Migração `V6__pagamento.sql` no Checkout, tabela `pagamento` do modelo §6/§9 com os estados de estorno:

- `estado` ∈ `PENDENTE`, `APROVADO`, `RECUSADO`, `FALHA`, `ESTORNO_PENDENTE`, `ESTORNADO`; `valor`; `gateway_transacao_id` `UNIQUE` (vazio até a resposta ou o webhook); `motivo_recusa`; `iniciado_em`, `concluido_em`, `estornado_em`.
- Índices únicos parciais: no máximo um `PENDENTE` e no máximo um `APROVADO` por pedido ("sem cobrança duplicada", modelo §6); índice parcial das `ESTORNO_PENDENTE` para o worker.
- O `BaseServiceIT` passa a esperar `"1:true"` … `"6:true"`. O Inventário não ganha migração (D2 é só código).

### D10. Estado `ESTORNADO` no masculino

O arquivo de decisões escreve `ESTORNADA`; a cobrança do simulador usa `APROVADO` e `RECUSADO`, e o webhook e o modelo do Checkout também. Para não misturar gêneros no mesmo enum, o estado é `ESTORNADO` na cobrança do simulador e no `PAGAMENTO` do Checkout; o campo de instante na resposta do estorno é `estornadaEm` (a cobrança, feminino, foi estornada).

### D11. Circuit breaker com Resilience4j (núcleo, sem integração Spring)

`io.github.resilience4j:resilience4j-circuitbreaker` 2.3.0, usado direto no adaptador (`gatewaypagamento/HttpGatewayPagamento`), sem `resilience4j-spring-boot3`, que ainda não acompanha o Spring Boot 4. Janela por contagem das últimas 10 chamadas, abre com 50% de falhas a partir de 5 chamadas, espera 30 s aberto e libera 2 chamadas de teste (`eventflow.pagamento.circuit-breaker.*`). Contam como falha: `5xx`, timeout e erro de conexão; `4xx` não (é erro da requisição, não indisponibilidade). O circuito é um bean, para os testes poderem reiniciá-lo, e as mudanças de estado vão ao log em `WARN`. A checagem do passo 3 de D8 adquire e devolve uma permissão (`tryAcquirePermission` + `releasePermission`), o que também faz a transição de aberto para meio-aberto depois da espera sem precisar de agendador. O estorno não passa pelo circuito: o worker já limita a frequência, e um estorno não deve ser barrado pelo histórico de cobranças.

*Alternativa descartada:* circuito escrito à mão. Pouco código, mas mais um componente de concorrência para testar; a biblioteca é pequena (só `resilience4j-core` e `slf4j-api` como dependências).

### D12. Camadas no Checkout

- `domain`: `Pagamento` (registro imutável com as transições `aprovar`, `recusar`, `falhar`, `exigirEstorno`, `estornar`), `EstadoPagamento`, `MotivoTransicao.PAGAMENTO_FALHOU` e o prazo da aprovação em `Pedido.aplicar(motivo, agora, margem)`; a checagem de início é `Pedido.prazoParaIniciarPagamento`.
- `application`: `PagamentoService` (início e consulta), `NotificacaoPagamentoService` (webhook), `EstornoService` (worker), portas `PagamentoRepository` e `GatewayPagamento` (resultado como tipo selado: aceita, sem resposta, falhou, não enviada), `WebhookSignature` (HMAC) e `PagamentoSettings` (margens).
- Adaptador novo `gatewaypagamento` (como o `inventario` da US-27), `api/PagamentoController` e `api/WebhookPagamentoController`, `persistence/JdbcPagamentoRepository`, `workers/EstornoWorker`, `config/PagamentoConfig`. O `ArchitectureTest` ganha a regra do pacote novo.
- `GET /api/checkout/pedidos/{id}` passa a trazer `pagamentos` (lista das tentativas), lida pelo `PagamentoService` no controlador, para a SPA mostrar o motivo de uma recusa.

### D13. Dados sensíveis

O número do cartão só existe na requisição e na chamada ao gateway: não é gravado nem logado no Checkout. O `hash_corpo` da chave de idempotência é o SHA-256 da requisição interpretada, que inclui o número; com cartões de teste isso é aceitável, e num gateway real a SPA enviaria um token do cartão no lugar do número (registrado em "Risks").

### D14. Testes

- Unitários: domínio (`Pagamento`, prazos de `Pedido`, `PAGAMENTO_FALHOU`), casos de uso com Mockito (início, falhas, webhook por estado, estorno), `WebhookSignature`, adaptador HTTP contra um servidor local (aceita, `5xx`, `4xx`, timeout, conexão recusada, circuito).
- `PagamentoIT` no Checkout (PostgreSQL real, Inventário e gateway falsos por HTTP, relógio controlado, webhooks assinados pelo teste): os cenários da spec `pagamento-pedido`, a `Idempotency-Key` na rota e a conclusão antes do webhook. O circuito é reiniciado entre os testes.
- Inventário: unitários de `Reserva` e do caso de uso por `pagoEm`; no `ConfirmacaoPagamentoIT`, o "pago no prazo, consumido depois" usa uma trava na linha da reserva para impedir o worker (que usa `SKIP LOCKED`) de expirá-la antes do consumidor.
- Simulador: estorno (aprovada, recusada, inexistente, chave), assinatura conferida pelo receptor de teste, subida sem o segredo.
- Gateway: `/internal/webhooks/pagamentos` não é roteado.
- Nada assere o formato dos logs (no CI eles saem em texto).

## Risks / Trade-offs

- [`order.paid` chega ao Inventário depois de a reserva ser liberada (Kafka ou relay fora por mais que a margem de 10 s)] → conflito detectado (D1.3: `WARN` + métrica), sem evento de volta ao Checkout: o cliente fica `PAGO` sem assento e o estorno é manual. Mitigação parcial: a margem e o D2. Próximo passo: evento `reservation.confirmation-failed` (ou similar) consumido pelo Checkout para estornar automaticamente.
- [Instância cai entre a transação 1 e a chamada ao gateway] → tentativa `PENDENTE` órfã e pedido `AGUARDANDO` até a expiração da reserva; a chave fica em processamento e é retomável depois de 60 s, mas a repetição recebe `409` `PAGAMENTO_EM_ANDAMENTO`. O cliente reserva de novo.
- [Timeout com cobrança nunca criada] → mesmo efeito do anterior; o cliente espera a expiração. Aceito pela história ("o resultado chega pelo webhook").
- [Rota interna acessível pela porta 8083 publicada no host] → só aceita corpo assinado; segredo de desenvolvimento no `.env.example`, como os demais.
- [Circuito por instância] → cada instância do Checkout tem o seu; com várias instâncias o circuito demora mais para abrir. Aceitável no Compose de uma instância.
- [Cartão no hash da chave de idempotência] → ver D13.
- [Estorno que nunca conclui (cobrança desconhecida no simulador reiniciado, que responde `404`)] → a tentativa fica `ESTORNO_PENDENTE` e a métrica de falhas cresce; é sinal para operação. O simulador guarda tudo em memória, então um reinício perde as cobranças.
- [Mudança de ambiente] → `PAGAMENTO_WEBHOOK_SECRET` passa a ser obrigatória; quem já tem `.env` precisa copiar a linha nova do `.env.example` (o Compose falha com mensagem clara).

## Migration Plan

- `V6__pagamento.sql`: só cria tabela e índices, sem dados.
- Atualizar o `.env` local a partir do `.env.example` (variável nova). Sem dados persistentes a migrar.
- Rollback: reverter o PR; a tabela `pagamento` fica sem uso e o Inventário volta a julgar pelo instante do consumo.

## Conflitos com os documentos

1. **C4 §4, §5.3 e §6.2** mostram o webhook entrando pelo API Gateway em `/api/checkout/webhooks/pagamentos`; passam a mostrar a rede interna (D4). A §3.3 tinha a lista de divergências "a resolver na US-30"; vira a descrição do que foi decidido.
2. **C4 §6.2** concluía a chave depois do `202` do gateway, e o modelo §9.3 falava em "transação do pagamento"; D7 alinha os dois.
3. **C4 §8, decisão 5** previa só o estorno; passa a citar as três camadas de D1.
4. **Modelo §6** (`PAGAMENTO.estado` sem estados de estorno) e **§12, ponto 1** (compensação em aberto) são atualizados; §6.1 ganha `PAGAMENTO_FALHOU` e o prazo da aprovação; §9.2 passa a citar o webhook como origem; §13 ganha a linha do `PAGAMENTO`.
5. **Spec `reserva-assentos`** ("Pagamento depois do prazo, antes do worker") e **`consistencia-pedido`** julgavam pelo instante do consumo; D2 muda para o `pagoEm` (deltas).
6. **Arquivo de decisões, D7 e D3**: ajustes da ordem de conclusão da chave e do nome `ESTORNADO` (D7 e D10 acima).
