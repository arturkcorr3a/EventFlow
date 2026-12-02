# Emissão

Emissão de ingressos e notificações. Consome do Kafka os eventos de pagamento confirmado, gera o ingresso em PDF com carimbo de tempo e QR Code, envia o comprovante e atualiza a tela do cliente em tempo real por WebSocket. O consumo das mensagens é idempotente.

## Estrutura

Projeto Spring Boot gerado a partir de [`services/_template`](../_template/) com `scripts/new-service.sh`. Os pacotes em `src/main/java/br/pucrs/eventflow/emissao/` seguem as camadas da [arquitetura C4](../../docs/arquitetura-c4.md) (seção 5):

| Pacote | Papel |
|---|---|
| `api` | Controladores HTTP/WebSocket, sob o prefixo `/api/emissao` |
| `application` | Casos de uso e portas de saída |
| `domain` | Regras de negócio em Java puro (alvo da cobertura mínima de 70%) |
| `persistence` | Acesso ao banco `emissao_db` |
| `messaging` | Consumidores e produtores Kafka |
| `workers` | Tarefas agendadas |
| `config` | Configuração do Spring |
| `document` | Adaptadores do documento do ingresso: token assinado (Nimbus JOSE), PDF com QR Code (Apache PDFBox e ZXing) e armazenamento dos PDFs (US-35) |

O teste `ArchitectureTest` (ArchUnit) impede dependências fora dessas regras.

Nomes: só os termos de domínio ficam em português (por exemplo, `Reserva`, `Pedido`, `EstadoReserva`), alinhados ao [modelo de dados](../../docs/modelo-dados-conceitual.md). O resto do código (classes técnicas, métodos, variáveis, testes, comentários e mensagens de log) fica em inglês, como em `ReservaRepository` e `PedidoController`.

## Configuração

| Variável | Obrigatória | Padrão | Uso |
|---|---|---|---|
| `DB_URL` | Sim | — | URL JDBC do banco `emissao_db` |
| `DB_USER` | Sim | — | Usuário do banco |
| `DB_PASSWORD` | Sim | — | Senha do banco |
| `PORT` | Não | `8084` | Porta HTTP |
| `KEYCLOAK_ISSUER_URI` | Sim | — | Emissor esperado no `iss` do JWT (`http://localhost:8180/realms/eventflow`) |
| `KEYCLOAK_JWK_SET_URI` | Sim | — | Chaves públicas (JWKS) do realm, para validar a assinatura do JWT |
| `INGRESSO_TOKEN_SECRET` | Sim | — | Chave HMAC que assina o token do QR Code dos ingressos, com no mínimo 32 bytes (US-35). No Compose, vem do `.env` da raiz |
| `PDF_STORAGE_DIR` | Sim | — | Diretório dos PDFs dos ingressos, criado na subida se não existir; no Compose, o volume `ingressos-pdf` em `/data/ingressos` (US-35) |
| `KAFKA_BOOTSTRAP_SERVERS` | Sim | — | Broker do Kafka: consumo de `order.paid` e publicação de `ticket.issued` pelo Outbox (US-34). No Compose, `kafka:9092` |
| `SMTP_HOST`, `SMTP_PORT` | Sim | — | Servidor de e-mail do comprovante (US-36); no Compose, o Mailpit (`mailpit:1025`) |
| `EMISSAO_EMAIL_REMETENTE` | Não | `EventFlow <ingressos@eventflow.local>` | Remetente do comprovante (US-36) |

As variáveis reservadas são definidas no `docker-compose.yml` para as histórias indicadas e ainda não são lidas pelo código. Sem uma variável obrigatória, o serviço não sobe e informa qual está faltando (`RequiredEnvironmentVariables`); com `INGRESSO_TOKEN_SECRET` de menos de 32 bytes, também não sobe, sem mostrar o valor. Valores de exemplo estão em [`.env.example`](.env.example). Quem já tinha um `.env` na raiz antes da US-35 precisa acrescentar `INGRESSO_TOKEN_SECRET` (o valor de exemplo está no [`.env.example` da raiz](../../.env.example)).

As migrações ficam em `src/main/resources/db/migration` e são aplicadas pelo Flyway na subida. A `V1__base.sql` não cria tabelas; as novas migrações começam em `V2`.

## Autorização

Toda rota sob `/api/emissao` exige um access token do realm `eventflow`, validado pelas chaves públicas (JWKS), pelo emissor e pela expiração; sem token válido, `401`. Os papéis vêm de `realm_access.roles` (US-14), por prefixo de caminho:

| Rota | Papel exigido |
|---|---|
| `/api/emissao/admin/**` | `ADMIN` |
| `/api/emissao/organizador/**` | `ORGANIZADOR` |
| `/api/emissao/operador/**` | `OPERADOR` |
| demais rotas de `/api/emissao` | qualquer papel |

Papel insuficiente recebe `403`, e nenhum papel substitui outro. Só `/actuator/health` é público. A matriz completa está na spec [`autorizacao-rbac`](../../openspec/specs/autorizacao-rbac/spec.md).

## Documento do ingresso

O caso de uso `DocumentoIngressoService.gerar(DadosIngresso)` (US-35) produz o documento de um ingresso e devolve o `qr_token` e o `pdf_ref`, que a emissão de ingressos (abaixo) grava no `INGRESSO` ao consumir `order.paid`. Ainda não há rota HTTP que o chame. Requisitos na spec [`ingresso-pdf`](../../openspec/specs/ingresso-pdf/spec.md).

- **Código** (`CodigoIngresso`): 12 caracteres do Base32 de Crockford (sem `I`, `L`, `O` e `U`), no formato `XXXX-XXXX-XXXX`, de um gerador aleatório seguro.
- **Token do QR Code** (`JwsTicketTokenSigner`): JWS compacto com HMAC-SHA256, cabeçalho `{"alg":"HS256","kid":"ingresso-v1"}` e conteúdo `sub` (id do ingresso), `cod` (código), `evt` (id do evento) e `iat` (instante da emissão). Os mesmos dados geram o mesmo token. A verificação recusa token alterado, assinado com outra chave, com outro algoritmo (inclusive `none`) ou malformado. A chave é `INGRESSO_TOKEN_SECRET` e nunca vai para o banco, o PDF ou os logs.
- **PDF** (`PdfBoxTicketRenderer`): uma página A4 com evento, data e hora, local, setor, assento (ou "Pista — sem assento marcado"), titular, código, o QR Code do token e o carimbo de tempo da emissão ("Emitido em … (horário de Brasília)" e o instante em UTC). As datas usam `America/Sao_Paulo`. O instante da emissão também é a data de criação nos metadados do PDF e o `iat` do token. Caracteres fora da fonte padrão do PDF (por exemplo, emojis) saem como `?`.
- **Armazenamento** (`LocalPdfStorage`): `<ingressoId>.pdf` em `PDF_STORAGE_DIR`, escrito num temporário oculto e ligado ao nome final num passo atômico que falha se o arquivo já existe. Assim, um PDF gravado nunca é regerado nem sobrescrito, e uma falha não deixa arquivo pela metade. A leitura pelo `pdf_ref` (para o anexo do e-mail da US-36) só aceita um nome simples terminado em `.pdf` dentro do diretório.

Com mais de uma instância da Emissão, o diretório precisa ser compartilhado entre elas (ou trocado por armazenamento de objetos); o Compose sobe uma só.

## Emissão de ingressos

A Emissão consome `order.paid` de `checkout.pedidos` no grupo `emissao` e emite os ingressos do pedido (US-34). Requisitos na spec [`emissao-ingressos`](../../openspec/specs/emissao-ingressos/spec.md); contrato das mensagens em [`estrutura-mensageria-kafka.md`](../../docs/estrutura-mensageria-kafka.md) (seções 4, 5.4, 5.5 e 6).

- **Uma transação por mensagem** (`EmissaoIngressosService`): grava a mensagem em `evento_processado`, cria um `ingresso` por item do pedido (o item é um lugar, então a pista gera um ingresso por lugar) com o código, o preço unitário, o `qr_token` e o PDF do documento do ingresso, e grava `ticket.issued` na `outbox`. O offset só é confirmado depois do commit (`ack-mode: record`). Os demais tipos de evento do tópico são ignorados.
- **Idempotência:** uma mensagem já registrada em `evento_processado` é descartada; um pedido que já tem ingressos também (republicação com outro `eventId`). A restrição única (`pedido_id`, `item_pedido_id`) é a última barreira.
- **Um assento, um ingresso:** a restrição única parcial (`evento_id`, `assento_id`) recusa um segundo ingresso para o mesmo assento; o pedido inteiro não é emitido e a mensagem vai para a DLT, com log de erro.
- **Retentativa e DLT** (`KafkaConsumerConfig`): falha transitória é retentada 3 vezes (1 s, 2 s e 4 s, a partir de `emissao.consumidor.backoff-inicial`) e depois vai para `checkout.pedidos.DLT`, na mesma partição, com os cabeçalhos de origem e da exceção. JSON inválido, `schemaVersion` diferente de 1, conteúdo inválido e assento já emitido vão direto para a DLT. Para reprocessar, republique a mensagem em `checkout.pedidos`: a idempotência evita duplicidade.
- **Outbox** (`OutboxRelay`, no padrão do Inventário): publica `ticket.issued` em `emissao.ingressos` com a chave `pedidoId`, `acks=all` e produtor idempotente; uma linha só é marcada depois da confirmação do Kafka. Desligável com `outbox.relay.enabled=false`.
- **PDFs órfãos:** se a transação desfaz depois de gravar um PDF, o arquivo fica no diretório sem `ingresso` que o referencie. Só acontece em falha no meio da emissão e nunca é confundido com outro ingresso; a limpeza ainda não existe.

Enquanto o Checkout não publica `order.paid`, dá para testar no ambiente local publicando uma mensagem no formato da seção 4 da mensageria em `checkout.pedidos` pela Kafka UI (`http://localhost:8090`), com a chave igual ao `pedidoId`. Os ingressos aparecem na tabela `ingresso` do `emissao_db`, os PDFs no volume `ingressos-pdf` e o `ticket.issued` no tópico `emissao.ingressos`.

## Comprovante por e-mail

Cada pedido emitido recebe um e-mail com o comprovante e os ingressos (US-36). Requisitos na spec [`notificacao-comprovante`](../../openspec/specs/notificacao-comprovante/spec.md).

- **Registro** (`TicketIssuedListener` e `NotificacaoService`): o consumidor de `ticket.issued` (o próprio tópico `emissao.ingressos`, grupo `emissao`) grava a mensagem em `evento_processado` e cria uma `notificacao` `PENDENTE` do canal `EMAIL`, numa transação. A restrição única (`pedido_id`, `canal`) garante um único e-mail por pedido, mesmo com mensagem repetida ou republicada. Mensagens inválidas (sem `pedidoId` ou `clienteEmail`) vão para `emissao.ingressos.DLT`, com a mesma política de retentativa do `order.paid`.
- **Envio** (`EnvioComprovanteWorker` e `EnvioComprovanteService`): a cada `emissao.notificacao.intervalo` (5 s), até 20 notificações vencidas são enviadas, uma transação por notificação com `FOR UPDATE SKIP LOCKED`. O e-mail (`SmtpEmailSender`) tem o assunto "Seus ingressos para &lt;evento&gt;", corpo em texto e HTML com o pedido, o evento, cada ingresso com setor, lugar, código e preço, o total pago (soma dos preços) e um PDF anexado por ingresso (`ingresso-<código>.pdf`), lido pelo `pdf_ref` sem ser regerado.
- **Retentativa:** uma falha do servidor de e-mail mantém a notificação `PENDENTE`, incrementa `tentativas`, grava `ultimo_erro` e adia a próxima tentativa: 1, 2, 4 e 8 minutos (`emissao.notificacao.espera-inicial` e `max-tentativas`). Depois da quinta falha, a notificação passa a `FALHA` e o fato vai para o log de erro. Nada disso afeta a emissão dos ingressos nem o consumo das mensagens. O servidor de e-mail também não entra no `/actuator/health`.
- **Entrega "pelo menos uma vez":** se o serviço cair entre o aceite do servidor de e-mail e o commit, o e-mail é reenviado uma vez na próxima tentativa.
- **Ver o e-mail no ambiente local:** a interface do Mailpit fica em `http://localhost:8025`.

## Executar localmente

O [`docker-compose.yml`](../../docker-compose.yml) da raiz sobe o serviço com o banco e as demais dependências (passo a passo no [README da raiz](../../README.md#ambiente-local)):

```bash
docker compose up -d --wait emissao
curl http://localhost:8084/actuator/health
```

Para rodar o serviço fora do contêiner (pela IDE ou com o Maven), suba as dependências pelo Compose e pare o contêiner do serviço, que usa a mesma porta. O [`.env.example`](.env.example) já aponta para o PostgreSQL do Compose:

```bash
docker compose up -d --wait emissao && docker compose stop emissao
set -a; source .env.example; set +a
./mvnw spring-boot:run
```

Os logs saem em JSON (formato ECS), uma linha por entrada.

## Verificações

| Comando | O que faz |
|---|---|
| `./mvnw spotless:apply` | Formata o código (google-java-format) |
| `./mvnw spotless:check checkstyle:check` | Lint, como na pipeline |
| `./mvnw test` | Testes unitários e regras de arquitetura |
| `./mvnw verify` | Unitários, integração com Testcontainers (requer Docker) e cobertura do domínio |
| `docker build -t eventflow-emissao .` | Imagem do serviço |
