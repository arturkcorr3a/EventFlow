# Proposal

## Why

A US-28 (épico E5) protege o Cliente contra compras duplicadas: um clique duplo ou uma nova tentativa depois de um erro de rede não podem criar dois pedidos nem duas cobranças. Hoje `POST /api/checkout/pedidos` (US-27) não exige `Idempotency-Key`; só a restrição única em `pedido.reserva_id` evita o segundo pedido, e a repetição recebe `409 PEDIDO_JA_EXISTE` em vez da resposta original. A rota de pagamento (US-30) vai precisar do mesmo mecanismo, e o modelo de dados (§9.3) já prevê a tabela `CHAVE_IDEMPOTENCIA` no PostgreSQL do Checkout.

Critérios de aceitação da história:

1. As rotas de criação de pedido e de pagamento exigem o cabeçalho `Idempotency-Key` (400 sem ele).
2. A mesma chave com o mesmo corpo devolve a resposta original sem reexecutar.
3. A mesma chave com corpo diferente devolve 422; duas requisições simultâneas com a mesma chave executam uma vez (a outra recebe 409).
4. As chaves expiram após 24 horas.

## What Changes

- **Banco (`V4__chave_idempotencia.sql`):** tabela `chave_idempotencia` da §9.3, com chave primária `(cliente_id, operacao, chave)`, `hash_corpo`, `estado` (`EM_PROCESSAMENTO`, `CONCLUIDA`), `status_http`, `corpo_resposta` (`jsonb`), `criada_em` e `expira_em`.
- **Componente reutilizável de idempotência** no Checkout: reserva a chave numa transação própria, confirmada antes da execução; devolve a resposta gravada quando a chave já foi concluída com o mesmo corpo; recusa com `422` uma chave reaproveitada com outro corpo e com `409` uma chave ainda em processamento; conclui a chave na mesma transação do efeito (o pedido, e na US-30 o pagamento); libera a chave quando a execução falha, para que a nova tentativa seja processada.
- **`POST /api/checkout/pedidos` passa a exigir `Idempotency-Key`** (1 a 255 caracteres). **BREAKING** para quem chama a rota sem o cabeçalho: passa a receber `400 IDEMPOTENCY_KEY_AUSENTE`. A SPA ainda não chama a rota; o gateway já libera o cabeçalho no CORS.
- **Resposta repetida** com o mesmo status, o mesmo corpo e o cabeçalho `Idempotent-Replayed: true`, como no simulador de pagamento (US-29); códigos de erro iguais aos do simulador (`IDEMPOTENCY_KEY_AUSENTE`, `IDEMPOTENCY_KEY_INVALIDA`, `IDEMPOTENCY_KEY_REUSADA`, `IDEMPOTENCY_KEY_EM_PROCESSAMENTO`).
- **Expiração em 24 horas:** chave vencida é ignorada e uma rotina agendada apaga as vencidas.
- **Documentação:** seção "Idempotência" no README do Checkout, com o passo a passo para a US-30 aplicar o componente à rota de pagamento; §9.3 e §13 do modelo de dados.

Fora do escopo: a rota de pagamento, `PAGAMENTO` e a chamada ao gateway (US-30); geração da chave na SPA (tela de checkout); mudanças no gateway (o CORS já aceita `Idempotency-Key`).

## Capabilities

### New Capabilities

- `idempotencia-checkout`: cabeçalho `Idempotency-Key` nas rotas de compra do Checkout — exigência, escopo da chave, resposta repetida, corpo divergente, concorrência, falha e expiração.

### Modified Capabilities

Nenhuma. A spec `pedido-estados` continua valendo para a criação do pedido; a exigência do cabeçalho fica na capability nova, que cita a rota.

## Impact

- **Checkout:** `api` (`PedidoController`, tratador de erros e o adaptador HTTP de idempotência), `application` (serviço e porta de idempotência; `PedidoService.criar` conclui a chave na sua transação), `persistence` (repositório JDBC), `workers` (limpeza), `config` (propriedades `eventflow.idempotencia`); `V4__chave_idempotencia.sql`; `application.yaml`.
- **Testes:** `PedidoIT` passa a enviar `Idempotency-Key` e ganha os cenários da capability; `BaseServiceIT` passa a esperar a migração 4.
- **Outras histórias:** a US-32 (em paralelo) cria `V5__evento_processado.sql` e também edita a lista de migrações do `BaseServiceIT` (conflito trivial previsto); seus testes já enviam `Idempotency-Key`. A US-30 aplica o componente à rota de pagamento.
- **Documentos:** `services/checkout/README.md`, `docs/modelo-dados-conceitual.md` (§9.3 e §13).
