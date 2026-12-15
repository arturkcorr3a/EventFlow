# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/simulador-pagamento`, `specs/ambiente-local` e `specs/pipeline-ci`. A arquitetura C4 trata o Gateway Bancário / Financeiro como sistema externo (seção 3.2), chamado pelo **Adaptador do Gateway de Pagamento** do Checkout e respondendo ao **Controlador de Webhook de Pagamento** (seção 5.3). O modelo de dados guarda o identificador da transação em `PAGAMENTO.gateway_transacao_id` (estados `PENDENTE`, `APROVADO`, `RECUSADO`, `FALHA`) e o identificador do webhook em `EVENTO_PROCESSADO`.

Esta história roda em paralelo com a US-27 e a US-31, que mexem em `services/checkout/`. As regras combinadas entre as três fixam o diretório `services/simulador-pagamento/`, o pacote `br.pucrs.eventflow.simulador`, a porta 8086 (a 8090 é do kafka-ui), nenhum banco, nenhum JWT, nenhuma rota no API Gateway, e dão a esta história a posse de `docker-compose.yml`, `.github/workflows/*`, `scripts/ci-components.sh`, `services/README.md` e `docs/arquitetura-c4.md` nesta rodada. Nenhum arquivo de `services/checkout/` é alterado.

## Goals / Non-Goals

**Goals:**
- Um contrato HTTP estável e documentado que a US-30 consiga consumir sem precisar alterar o simulador.
- Cenários de teste reproduzíveis por cartão (uso manual e testes de ponta a ponta) e por configuração em tempo de execução (testes de timeout e circuit breaker, que precisam ligar e desligar a falha).
- Webhook com identificador estável, para exercitar o consumidor idempotente do Checkout (`EVENTO_PROCESSADO`).

**Non-Goals:**
- Fidelidade a um gateway real (3-D Secure, captura separada, estorno, parcelamento, moedas).
- Persistência entre reinícios, autenticação das chamadas e assinatura do webhook.
- Qualquer código do Checkout (adaptador, controlador de webhook, `PAGAMENTO`, circuit breaker), que é da US-30.

## Decisions

### D1. Serviço próprio gerado do modelo, sem banco nem segurança

O serviço é gerado com `scripts/new-service.sh simulador 8086` (o script usa o nome como pacote Java e não aceita hífen) e depois movido para `services/simulador-pagamento/`, com `artifactId` `eventflow-simulador-pagamento`, `spring.application.name` `simulador-pagamento` e a classe `SimuladorApplication`. Do modelo saem o JDBC, o Flyway, o driver do PostgreSQL, o Testcontainers, o Failsafe, a migração base, o `BaseServiceIT`, o pacote `persistence` de banco e o `RequiredEnvironmentVariables` (não há variável obrigatória; todas têm padrão). Ficam o Actuator só com `health`, os logs ECS em JSON, Spotless, Checkstyle, JaCoCo com o gate do `domain`, o ArchUnit das camadas e o Dockerfile com `HEALTHCHECK`.

Alternativas: (a) WireMock ou Mockoon com *stubs* — descartado, porque o comportamento pedido (idempotência com estado, webhook atrasado, repetição com o mesmo identificador, configuração em tempo de execução) exigiria extensões e ficaria fora do padrão de testes e de pipeline do projeto; (b) um *profile* dentro do Checkout — descartado, porque o simulador é um sistema externo na arquitetura C4 e teria de ser desligado em produção, além de conflitar com a US-27/US-31.

Os endpoints usam o prefixo `/api/simulador-pagamento`, seguindo a convenção `/api/<servico>` de `services/README.md`, embora o gateway não roteie esse prefixo.

### D2. Estado em memória

Cobranças, chaves de idempotência e configuração ficam em `ConcurrentHashMap` e `AtomicReference`, atrás de portas (`CobrancaRepository`, `IdempotencyStore`) declaradas em `application` e implementadas em `persistence`. O simulador é uma ferramenta de desenvolvimento e teste: perder o estado num reinício não afeta o EventFlow, cujo registro da cobrança fica em `PAGAMENTO` no `checkout_db`. Um banco próprio exigiria `simulador_db`, usuário no `init-databases.sh` e dependência do PostgreSQL no Compose, sem ganho para os critérios. Não há expiração das chaves: o volume de um ambiente de desenvolvimento é pequeno e o reinício zera tudo.

### D3. Resultado: cartão de teste, sobreposto pelo modo configurado

O domínio decide um `Cenario` (`APROVADO`, `RECUSADO`, `ATRASO`, `ERRO`) com motivo de recusa (`CARTAO_RECUSADO`, `SALDO_INSUFICIENTE`). Com o modo `CARTAO` (padrão), vale a tabela de cartões da spec, e um número desconhecido aprova, para que qualquer cartão de exemplo funcione; com outro modo, o modo vale para qualquer cartão. A ordem (configuração acima do cartão) é necessária para a US-30: o teste de circuit breaker liga `ERRO` para todas as chamadas e volta a `CARTAO` para ver o circuito fechar.

Os números seguem o costume dos gateways reais (prefixo `4` de Visa, 16 dígitos) e são fáceis de reconhecer. Só os quatro últimos dígitos são guardados na cobrança e devolvidos (`cartaoFinal`); o número completo entra apenas no *hash* de idempotência e nunca é registrado em log.

### D4. O que cada cenário faz na resposta síncrona e no webhook

| Cenário | Resposta à criação | Webhook |
|---|---|---|
| `APROVADO` | `202`, `PENDENTE` | `APROVADO` |
| `RECUSADO` | `202`, `PENDENTE` | `RECUSADO` com motivo |
| `ATRASO` | `202` só depois de `atrasoRespostaMs` (padrão 10000 ms) | `APROVADO` |
| `ERRO` | `500` `FALHA_SIMULADA`, sem cobrança | nenhum |

A recusa sai pelo webhook, e não na resposta síncrona, porque a arquitetura (seção 3.2 e diagrama 6.2) descreve a cobrança como `202 Accepted` seguida de webhook com aprovação ou recusa. O erro é síncrono porque é isso que o timeout e o circuit breaker da US-30 precisam observar; no modelo de dados, ele corresponde ao `PAGAMENTO` em `FALHA`, decidido pelo Checkout. O atraso aprova no fim, para separar o efeito do tempo do efeito do resultado.

O atraso da resposta acontece na thread da requisição (`Thread.sleep`), com *virtual threads* ligadas (`spring.threads.virtual.enabled`), para que muitas chamadas lentas durante um teste de carga ou de circuit breaker não esgotem o *pool* do Tomcat. O limite de 120000 ms por atraso evita que uma configuração errada prenda requisições indefinidamente.

### D5. Webhook: identificador estável, corpo congelado e duas formas de repetição

No primeiro envio (passado `atrasoWebhookMs`, padrão 1000 ms, agendado num `ScheduledExecutorService`), a cobrança sai de `PENDENTE` para o estado final e a notificação é congelada: `webhookId` (UUID gerado na criação), `ocorridoEm` e os demais campos. Toda entrega serializa a mesma notificação, então o corpo é idêntico byte a byte; o número da tentativa vai só no cabeçalho `X-Webhook-Tentativa`, e o `webhookId` também vai em `X-Webhook-Id`. O Checkout grava o `webhookId` em `EVENTO_PROCESSADO`.

Repetição:
- **Automática:** se o destino não responde `2xx` dentro de `SIMULATOR_WEBHOOK_TIMEOUT_MS` (padrão 5000 ms) ou recusa a conexão, a entrega é reagendada após `SIMULATOR_WEBHOOK_RETRY_INTERVAL_MS` (padrão 2000 ms), até `SIMULATOR_WEBHOOK_MAX_ATTEMPTS` (padrão 5) tentativas. Intervalo fixo, e não exponencial, para os testes serem previsíveis.
- **Manual:** `POST /cobrancas/{transacaoId}/webhook/reenvios` faz uma entrega imediata e síncrona e responde `200` com a tentativa, o status HTTP do destino e se foi entregue. Síncrona para que o `curl` mostre na hora o que o Checkout respondeu. Ela não reinicia as tentativas automáticas.

A `urlRetorno` vem em cada cobrança, e não de uma variável de ambiente, para que os testes da US-30 apontem o webhook para o servidor que quiserem (Checkout real, WireMock ou outro). O envio usa o `java.net.http.HttpClient` do JDK, sem dependência nova.

### D6. Idempotency-Key no simulador

Obrigatório na criação de cobrança, porque um gateway real cobra duas vezes se o cliente repetir sem chave, e a US-30 deve sempre mandá-lo (por exemplo, o `PAGAMENTO.id`). Semântica alinhada à `CHAVE_IDEMPOTENCIA` do Checkout (seção 9.3 do modelo de dados), para que o grupo tenha um só modelo mental:

- a chave é registrada como em processamento antes de qualquer efeito (inclusive antes do atraso), com o *hash* SHA-256 do corpo normalizado (`valor` sem zeros à direita);
- concluída e com o mesmo *hash*: devolve status e corpo guardados, com `Idempotent-Replayed: true`, sem nova cobrança nem novo webhook — isso vale mesmo que o modo tenha mudado depois;
- *hash* diferente: `422` `IDEMPOTENCY_KEY_REUSADA`;
- ainda em processamento (caso típico: o Checkout estourou o timeout no cartão de atraso e tentou de novo): `409` `IDEMPOTENCY_KEY_EM_PROCESSAMENTO`;
- `500` simulado ou `400`: a chave é liberada, e a repetição é processada como nova. Gravar o erro prenderia a chave numa falha que o circuit breaker espera ver passar.

O escopo da chave é global (o simulador tem um só cliente, o Checkout).

### D7. Camadas e nomes

- `domain`: `Cobranca`, `EstadoCobranca`, `Cenario`, `MotivoRecusa`, `ModoSimulacao`, `CartoesTeste`, `ConfiguracaoSimulador`, `DadosCobranca`, `NotificacaoPagamento` e as exceções de validação, em Java puro e com o gate de 70%.
- `application`: `CobrancaService` (criação, consulta, reenvio), `WebhookDeliveryService` (entregas e novas tentativas), `ConfiguracaoService` e as portas `CobrancaRepository`, `IdempotencyStore` e `WebhookSender`.
- `persistence`: repositórios em memória. `messaging`: `HttpWebhookSender`. `api`: controladores, DTOs e o tratador de erros com o corpo `{codigo, mensagem, campos}` usado pelos outros serviços. `config`: propriedades `simulator.*` e o agendador. Sem `workers`: o agendamento do webhook é disparado pela criação.

Os termos do simulador (`Cobranca`, `cartão`, `webhook` em rotas e campos JSON) ficam em português, como o resto da API do projeto; variáveis de ambiente, classes técnicas e logs ficam em inglês.

### D8. Pipeline: componente Maven sem integração, com gate do `domain`

No catálogo de `scripts/ci-components.sh` o simulador entra com `"domain": false` (não é um serviço de domínio e não tem testes com contêineres, como o gateway), `"package": "simulador"` e `"coverageGate": true`. O gate do `ci.yml` passa a rodar quando `matrix.domain || matrix.coverageGate`, e o relatório de cobertura recebe `nome:pacote` quando o pacote difere do nome, porque `scripts/coverage-report.sh` deduzia o pacote do nome do componente (`br.pucrs.eventflow.simulador-pagamento.domain` não existe). Alternativa descartada: marcar o simulador como `domain: true`, o que o faria passar pelo estágio 4 sem nenhum teste de integração e contradiria a spec `pipeline-ci`.

Também: filtro `simulador-pagamento` no job `changes`, entrada no `bake-action` do *smoke test* (`simulador-pagamento.tags=eventflow-simulador-pagamento`, cache do escopo do estágio 5) e item na matriz do `release.yml`.

### D9. Compose e verificação do ambiente

Serviço `simulador-pagamento` com `build: services/simulador-pagamento`, porta `8086:8086`, `PORT` e as variáveis `SIMULATOR_*` com os padrões explícitos, sem `depends_on`. O healthcheck vem do `HEALTHCHECK` do Dockerfile, como nos demais serviços. Nenhum contêiner depende dele, coerente com a regra do Compose de que chamadas entre serviços não são dependência de subida: o Checkout precisa tolerar o gateway fora (é o cenário do circuit breaker). O Checkout ganha a variável reservada `PAGAMENTO_GATEWAY_URL: http://simulador-pagamento:8086`, para a US-30. `scripts/check-environment.sh` passa a verificar `/actuator/health` do simulador na porta 8086; a lista de dependências esperadas não muda.

### D10. Conflitos com os documentos de planejamento (apontados, não resolvidos aqui)

1. **Webhook pelo API Gateway.** Os diagramas de contêineres (seção 4) e de sequência (6.2) da arquitetura mostram o webhook entrando pelo API Gateway (`FIN -> APIGW`, `POST /api/checkout/webhooks/pagamentos`). As regras desta rodada dizem que o Checkout chama o simulador direto pela rede interna e que o simulador não tem rota no gateway. O simulador só posta na `urlRetorno` recebida, então os dois caminhos funcionam; a escolha fica com a US-30. Pelo gateway, a rota de webhook teria de aceitar requisição sem JWT (o gateway deixa passar requisição sem token, mas o Checkout exige token fora das rotas públicas da spec `autorizacao-rbac`). Pela rede interna (`http://checkout:8083/...`), não há essa mudança. Registrado em `docs/arquitetura-c4.md`.
2. **Estorno.** A decisão 5 da seção 8 da arquitetura prevê estorno junto ao gateway quando a aprovação chega depois da expiração, e o ponto 1 da seção 12 do modelo de dados deixa essa compensação em aberto. A US-29 não pede estorno, e o simulador não o implementa; quem decidir a compensação acrescenta a rota.
3. **Recusa assíncrona e `FALHA`.** O modelo de dados tem `PAGAMENTO.estado = FALHA`, mas o webhook só informa `APROVADO` ou `RECUSADO`: a falha é a resposta `500` ou o timeout, e o Checkout decide gravar `FALHA`. Não é contradição, mas a US-30 precisa saber.
4. **Segurança do webhook.** A arquitetura não define como o Checkout autentica o webhook. O simulador não assina as notificações; se a US-30 expuser a rota, a assinatura (por exemplo, HMAC do corpo) entra no simulador nessa história.

## Risks / Trade-offs

- [Chamadas lentas do cartão de atraso ocupam o servidor] → *virtual threads* e limite de 120000 ms por atraso.
- [Testes com tempo (atrasos e novas tentativas) podem oscilar no CI] → nos testes os atrasos ficam em dezenas a centenas de milissegundos, as asserções esperam por condição com prazo folgado em vez de dormir um tempo fixo, e os limites inferiores (o `202` só depois do atraso) são verificados com tolerância.
- [Configuração global em tempo de execução vaza entre testes que rodam em paralelo contra o mesmo simulador] → documentado no README: quem altera a configuração restaura com `DELETE` ao terminar; os testes do próprio serviço restauram em `@AfterEach`.
- [Endpoint de configuração sem autenticação exposto na porta 8086 do host] → aceitável para um simulador só de desenvolvimento; não há imagem de produção do EventFlow que o inclua.
- [Estado em memória cresce sem limite] → o volume em desenvolvimento é pequeno e o reinício zera o estado.

## Migration Plan

Serviço novo, sem migração de dados. Reverter é remover o diretório e as entradas da pipeline e do Compose. A US-30 passa a depender do contrato documentado no README do serviço.
