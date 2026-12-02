# Design

## Context

Motivação e critérios: ver `proposal.md`. Requisitos: spec `idempotencia-checkout`.

Estado atual do Checkout (US-27, US-31):

- `PedidoController.criar` chama `PedidoService.criar(cliente, reservaId, token)`. O caso de uso lê a reserva e o evento no Inventário **antes** de abrir a transação (para nenhuma conexão esperar o Inventário) e depois grava pedido, histórico e outbox numa transação curta (`TransactionOperations`).
- A resposta `201` é um JSON completo do pedido (`PedidoResponse`), sem estado de sessão, pensado para ser gravado e repetido (design da US-27, D10).
- `pedido.reserva_id` é único: dois pedidos para a mesma reserva já são impossíveis, mas a repetição hoje recebe `409 PEDIDO_JA_EXISTE`, não a resposta original.
- O modelo de dados §9.3 define `CHAVE_IDEMPOTENCIA` com chave `(cliente_id, operacao, chave)`, `EM_PROCESSAMENTO` confirmado antes da execução e conclusão na mesma transação do pedido ou do pagamento.
- O simulador de pagamento (US-29) já implementa a mesma semântica em memória: códigos `IDEMPOTENCY_KEY_*`, cabeçalho `Idempotent-Replayed: true`, erro não fica gravado na chave.
- A US-32 trabalha em paralelo no mesmo serviço; a divisão de arquivos está combinada (a US-28 não edita `domain/*`, `PedidoRepository` nem `JdbcPedidoRepository`).

## Goals / Non-Goals

**Goals:**

- Um componente único, aplicado hoje à criação de pedido e pronto para a rota de pagamento da US-30 com poucas linhas.
- Garantia de "executa uma vez" apoiada no PostgreSQL (sem Redis, sem trava em memória), válida com várias instâncias do Checkout.
- Nenhuma conexão de banco presa durante a chamada ao Inventário (ou, na US-30, ao gateway).

**Non-Goals:**

- Rota de pagamento, `PAGAMENTO` e chamada ao gateway (US-30).
- Geração da chave na SPA; idempotência em rotas de leitura (`GET` já é idempotente).
- Guardar respostas de erro.

## Decisions

### D1. Serviço de aplicação mais adaptador HTTP, não um filtro de servlet

O C4 (§5.4, "Filtro / Interceptor de Idempotência HTTP") descreve um filtro. Um filtro de servlet, porém, não consegue concluir a chave na transação do pedido sem abrir uma transação em volta de toda a requisição, o que prenderia uma conexão durante a chamada ao Inventário e contrariaria o desenho da US-27. A solução tem três partes:

- `application/IdempotencyService`: reserva, conclui, libera e limpa chaves; não conhece HTTP.
- `api/IdempotentRequests`: o "interceptor" da borda. Valida o cabeçalho, calcula o hash da requisição, reserva a chave, devolve a resposta gravada ou executa o caso de uso, e libera a chave se ele falhar.
- O caso de uso recebe um `IdempotentCompletion<T>` e o chama **dentro** da sua transação com o resultado; o adaptador transforma o resultado na resposta HTTP e a grava.

Alternativas: filtro de servlet com transação em volta da requisição (prende conexão; descartado); `HandlerInterceptor` com `ResponseBodyAdvice` para capturar o corpo (concluiria depois do commit do pedido, fora da mesma transação; descartado); anotação com AOP (mais mágica para o mesmo resultado).

### D2. Escopo da chave: cliente + operação

Chave primária `(cliente_id, operacao, chave)`, como na §9.3. `cliente_id` é o `sub` do token; `operacao` é `CRIAR_PEDIDO` (e `PAGAR_PEDIDO` na US-30), um nome lógico por rota de compra. Assim uma chave de um cliente nunca colide com a de outro (nem revela que existe), e o mesmo valor pode ser usado na criação e no pagamento do mesmo pedido.

### D3. "Mesmo corpo" é o mesmo conteúdo, não os mesmos bytes

`hash_corpo` é o SHA-256 (hex) do JSON canônico da requisição já desserializada: o adaptador serializa de novo o objeto da requisição (para a criação, `PedidoRequest(reservaId)`), o que ignora espaços, ordem de campos, campos desconhecidos e maiúsculas no UUID. Parâmetros de caminho entram no objeto canônico (a US-30 inclui o `pedidoId`). É o mesmo critério do simulador (hash do conteúdo normalizado). Alternativa: hash dos bytes brutos — uma diferença de formatação viraria `422`; descartado.

### D4. Reserva da chave numa transação própria, já confirmada

`IdempotencyService.claim` roda em `REQUIRES_NEW`:

1. `INSERT ... ON CONFLICT DO NOTHING` com `EM_PROCESSAMENTO`, `criada_em = agora`, `expira_em = agora + 24 h`. Inseriu → começa a execução.
2. Senão, lê a linha existente e decide:

| Linha existente | Resultado |
|---|---|
| `expira_em` vencido | retoma a chave (como nova) |
| `hash_corpo` diferente | `422` `IDEMPOTENCY_KEY_REUSADA` |
| `CONCLUIDA`, mesmo hash | resposta gravada, com `Idempotent-Replayed: true` |
| `EM_PROCESSAMENTO`, mesmo hash, dentro do limite de processamento | `409` `IDEMPOTENCY_KEY_EM_PROCESSAMENTO` |
| `EM_PROCESSAMENTO`, mesmo hash, além do limite (D8) | retoma a chave |

A retomada é um `UPDATE ... WHERE criada_em = <valor lido>`: se outra requisição retomou antes, o `UPDATE` não afeta linha e a resposta é `409`. Com `READ COMMITTED`, o `ON CONFLICT` espera a transação concorrente que inseriu a mesma chave, então duas reservas simultâneas nunca começam juntas.

### D5. Conclusão na transação do efeito, protegida pela marca da reserva

`criada_em` da linha funciona como marca da reserva: `claim` a devolve, e `complete` faz `UPDATE ... SET estado = 'CONCLUIDA', status_http, corpo_resposta WHERE ... AND estado = 'EM_PROCESSAMENTO' AND criada_em = <marca>`, com `Propagation.MANDATORY` (só roda dentro da transação do caso de uso). Zero linhas afetadas significa que a chave foi retomada por outra requisição (D8): `complete` lança `IllegalStateException` e a transação do pedido é desfeita. `PedidoService.criar` ganha o parâmetro `IdempotentCompletion<PedidoDetalhado>` e o chama dentro da transação, depois de gravar pedido, histórico e outbox; a sobrecarga antiga, sem o parâmetro, continua para chamadas internas e testes.

### D6. O que é gravado como "resposta original"

`status_http` e `corpo_resposta` (`jsonb`), como na §9.3, e só de respostas de sucesso (2xx). O corpo é o mesmo JSON enviado na primeira resposta, serializado pelo mesmo `JsonMapper` do Spring MVC. Dois detalhes:

- **`Location`** não é coluna do modelo. Na repetição da criação, o adaptador a reconstrói a partir do `id` do corpo gravado (`/api/checkout/pedidos/{id}`). Alternativa: coluna nova `location` (desvio do modelo sem ganho real; descartado).
- **`jsonb`** guarda o mesmo conteúdo, mas pode reordenar as chaves do objeto. A repetição é igual em campos e valores, não byte a byte. Alternativa: `text` (desvio do modelo; descartado).

A repetição devolve `Content-Type: application/json` e `Idempotent-Replayed: true`. A primeira resposta não leva o cabeçalho, como no simulador.

### D7. Falha libera a chave

Se o caso de uso lança exceção (erro de negócio como `404`/`409`, Inventário fora do ar, falha do banco), o adaptador apaga a linha `EM_PROCESSAMENTO` com a sua marca (`DELETE ... WHERE criada_em = <marca>`), em transação própria. A nova tentativa com a mesma chave é processada como nova — o caso "nova tentativa após erro de rede" da história. Nada do efeito ficou gravado, porque a conclusão está na transação do pedido. Igual ao simulador ("o erro simulado não fica gravado na chave"). Alternativa: gravar também respostas de erro (como faz o Stripe) — prenderia o cliente num `503` por 24 h; descartado.

### D8. Limite de processamento: chave presa não bloqueia 24 h

Se a instância cair entre a reserva e a conclusão, a linha fica `EM_PROCESSAMENTO` e, sem tratamento, toda repetição receberia `409` até expirar. Uma chave em processamento há mais de `eventflow.idempotencia.processing-timeout` (padrão 60 s, bem acima dos tempos-limite do Inventário, 2 s de conexão e 5 s de leitura) pode ser retomada por uma requisição com o mesmo corpo (D4). Se a requisição original ainda estiver viva e tentar concluir, D5 desfaz o seu efeito; na criação de pedido, a restrição única de `reserva_id` também impede o segundo pedido.

### D9. Expiração e limpeza

`expira_em = criada_em + eventflow.idempotencia.ttl` (padrão `24h`), gravado na reserva. Chave vencida é tratada como inexistente (D4). O worker `IdempotencyKeyCleanup` roda a cada `eventflow.idempotencia.cleanup-interval-ms` (padrão 1 h) e apaga as linhas com `expira_em <= agora`; índice em `expira_em`. A limpeza não é necessária para a correção, só para o tamanho da tabela.

### D10. Códigos de erro e ordem das verificações

Os do simulador: `400` `IDEMPOTENCY_KEY_AUSENTE` (ausente ou em branco), `400` `IDEMPOTENCY_KEY_INVALIDA` (mais de 255 caracteres), `422` `IDEMPOTENCY_KEY_REUSADA`, `409` `IDEMPOTENCY_KEY_EM_PROCESSAMENTO`. Ordem: token (`401`, Spring Security) → cabeçalho (`400`) → corpo (`400` `REQUISICAO_INVALIDA`) → reserva da chave. Requisição inválida não grava chave. JSON malformado é recusado pelo Spring antes do método (`400` `REQUISICAO_INVALIDA`), ainda que falte o cabeçalho; nos dois casos o status é `400`.

### D11. Como a US-30 aplica à rota de pagamento

1. `PagamentoController` recebe `@RequestHeader(name = "Idempotency-Key", required = false) String key` e chama `idempotentRequests.execute(IdempotencyKey.of(clienteId, IdempotencyOperation.PAGAR_PEDIDO, key), canonico, completion -> service.pagar(..., completion), render, location)`, onde `canonico` inclui o `pedidoId` do caminho e o corpo.
2. O caso de uso de pagamento chama `completion.complete(resultado)` dentro da transação que grava `PAGAMENTO` e a transição para `AGUARDANDO`.
3. Atenção: o C4 §6.2 desenha a conclusão da chave **depois** da chamada ao gateway; se a US-30 cobrar fora da transação, ela precisa decidir onde concluir (ver Conflitos, item 3).

### D12. Configuração

Bloco `idempotencia:` no fim de `eventflow:` do `application.yaml` (`ttl`, `processing-timeout`, `cleanup-interval-ms`), lido por `config/IdempotencyProperties` (`@ConfigurationProperties`). Nenhuma variável de ambiente nova.

## Conflitos com os documentos de planejamento

1. **C4 §5.4 fala em "Web Filter / Interceptor".** A implementação é um adaptador na camada `api` chamado pelo controlador mais um serviço de aplicação (D1), porque a §9.3 exige a conclusão na transação do pedido. O papel do componente é o mesmo; só o mecanismo muda. Sugestão: ajustar o texto do C4 quando a US-30 também aplicar o componente.
2. **§9.3 não diz o que acontece quando a execução falha ou a instância cai.** Decidido: falha libera a chave (D7); chave presa além do limite de processamento pode ser retomada (D8). A §9.3 foi complementada com essas duas linhas.
3. **C4 §6.2 (sequência do pagamento) conclui a chave depois da chamada ao gateway, numa etapa separada da transição do pedido**, enquanto a §9.3 pede a conclusão na mesma transação do pagamento. Não afeta a criação de pedido; fica para a US-30 decidir.
4. **`Location` não está no modelo** (só `status_http` e `corpo_resposta`); reconstruída na repetição (D6).
5. **Spec `pedido-estados`** descreve a criação sem o cabeçalho. Não foi alterada (combinado com a US-32); a exigência fica na spec nova, que cita a rota. Os cenários de criação continuam valendo com a chave enviada.

## Risks / Trade-offs

- [Clientes atuais da rota sem o cabeçalho passam a receber `400`] → a SPA ainda não chama a rota; testes da US-32 já enviam a chave; README documenta.
- [Repetição não é byte a byte igual, por causa do `jsonb`] → mesmos campos e valores; testes comparam o JSON interpretado.
- [Requisição original lenta além de 60 s retomada por outra] → o efeito da original é desfeito (D5) e o da criação ainda é protegido por `reserva_id` único; limite configurável.
- [Tabela cresce entre limpezas] → linhas pequenas, limpeza horária indexada por `expira_em`.
- [Conflito de merge com a US-32 no `BaseServiceIT`] → previsto: a lista final fica `"1:true", ..., "5:true"`.

## Migration Plan

`V4__chave_idempotencia.sql` só cria a tabela e o índice; não mexe em dados. Rollback: reverter o código e, se preciso, `DROP TABLE chave_idempotencia` numa migração nova (o Flyway não desfaz migrações aplicadas). A US-32 usa `V5`; num banco novo o Flyway aplica as duas em ordem, independentemente da ordem de merge. Ponto de atenção: se a US-32 entrar primeiro e um banco local já tiver aplicado a `V5`, a `V4` chega "fora de ordem" e o Flyway recusa a subida (validação padrão); nesse caso, recriar o volume do `checkout_db` local. O CI sempre usa bancos novos.
