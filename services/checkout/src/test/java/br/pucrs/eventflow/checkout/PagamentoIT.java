package br.pucrs.eventflow.checkout;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.checkout.application.EstornoService;
import br.pucrs.eventflow.checkout.application.PedidoService;
import br.pucrs.eventflow.checkout.application.WebhookSignature;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scenarios of the pagamento-pedido spec (US-30), and of the payment parts of pedido-estados,
 * idempotencia-checkout and autorizacao-rbac, over HTTP and against a real PostgreSQL. The test
 * plays Keycloak, the Inventário and the payment gateway (an HTTP server whose answer each test
 * chooses), signs the webhooks itself and owns the clock of the service. The refund worker is off:
 * the tests run it through {@link EstornoService}.
 */
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class PagamentoIT {

  static final String ISSUER = "http://localhost:8180/realms/eventflow";
  static final String PEDIDOS = "/api/checkout/pedidos";
  static final String WEBHOOK = "/internal/webhooks/pagamentos";
  static final String SECRET = "segredo-de-teste-com-mais-de-32-bytes";
  static final String URL_RETORNO = "http://checkout.test/internal/webhooks/pagamentos";
  static final String CARTAO = "4111111111111111";
  static final Duration TIMEOUT = Duration.ofMillis(500);
  static final Duration CIRCUITO_ABERTO = Duration.ofSeconds(1);

  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));
  static final MutableClock CLOCK = new MutableClock(Instant.now().truncatedTo(ChronoUnit.MICROS));
  static final Map<String, String> INVENTARIO_ROUTES = new ConcurrentHashMap<>();
  static final List<Cobranca> COBRANCAS = new CopyOnWriteArrayList<>();
  static final List<Estorno> ESTORNOS = new CopyOnWriteArrayList<>();
  static final AtomicReference<Gateway> GATEWAY_MODE = new AtomicReference<>(Gateway.ACEITA);
  static final AtomicReference<Integer> ESTORNO_STATUS = new AtomicReference<>(200);

  static final RSAKey REALM_KEY;
  static final HttpServer JWKS;
  static final HttpServer INVENTARIO;
  static final HttpServer GATEWAY;
  static final ConfigurableApplicationContext SERVICE;
  static final JdbcClient JDBC;
  static final PedidoService PEDIDO_SERVICE;
  static final EstornoService ESTORNO_SERVICE;
  static final CircuitBreaker CIRCUIT_BREAKER;
  static final WebhookSignature SIGNATURE = new WebhookSignature(SECRET);

  static final HttpClient HTTP = HttpClient.newHttpClient();
  static final JsonMapper JSON = JsonMapper.builder().build();

  static {
    try {
      PG.start();
      REALM_KEY = new RSAKeyGenerator(2048).keyID("realm-key").generate();
      JWKS = jwksServer(REALM_KEY);
      INVENTARIO = inventarioServer();
      GATEWAY = gatewayServer();
      SERVICE =
          new SpringApplicationBuilder(CheckoutApplication.class)
              .initializers(context -> context.getBeanFactory().registerSingleton("clock", CLOCK))
              .run(
                  "--DB_URL=" + PG.getJdbcUrl(),
                  "--DB_USER=" + PG.getUsername(),
                  "--DB_PASSWORD=" + PG.getPassword(),
                  "--PORT=0",
                  "--KEYCLOAK_ISSUER_URI=" + ISSUER,
                  "--KEYCLOAK_JWK_SET_URI=http://localhost:"
                      + JWKS.getAddress().getPort()
                      + "/certs",
                  // The outbox relay stays off: the tests read the outbox table.
                  "--KAFKA_BOOTSTRAP_SERVERS=localhost:9094",
                  "--outbox.relay.enabled=false",
                  "--PAGAMENTO_WEBHOOK_SECRET=" + SECRET,
                  "--INVENTARIO_URL=http://localhost:" + INVENTARIO.getAddress().getPort(),
                  "--PAGAMENTO_GATEWAY_URL=http://localhost:" + GATEWAY.getAddress().getPort(),
                  "--PAGAMENTO_WEBHOOK_URL=" + URL_RETORNO,
                  "--eventflow.pagamento.gateway.timeout=" + TIMEOUT.toMillis() + "ms",
                  // Opens with half of the last 4 calls failed, from 2 calls on, for 1 s.
                  "--eventflow.pagamento.circuit-breaker.sliding-window-size=4",
                  "--eventflow.pagamento.circuit-breaker.minimum-number-of-calls=2",
                  "--eventflow.pagamento.circuit-breaker.wait-duration-in-open-state="
                      + CIRCUITO_ABERTO.toMillis()
                      + "ms",
                  "--eventflow.pagamento.circuit-breaker.permitted-calls-in-half-open-state=1",
                  "--eventflow.pagamento.estorno.enabled=false");
      JDBC = SERVICE.getBean(JdbcClient.class);
      PEDIDO_SERVICE = SERVICE.getBean(PedidoService.class);
      ESTORNO_SERVICE = SERVICE.getBean(EstornoService.class);
      CIRCUIT_BREAKER = SERVICE.getBean(CircuitBreaker.class);
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  @BeforeEach
  void resetGateway() {
    GATEWAY_MODE.set(Gateway.ACEITA);
    ESTORNO_STATUS.set(200);
    CIRCUIT_BREAKER.reset();
  }

  @AfterAll
  static void stop() {
    SERVICE.close();
    JWKS.stop(0);
    INVENTARIO.stop(0);
    GATEWAY.stop(0);
    PG.stop();
  }

  // ---------------------------------------------------------------- start of the payment

  @Test
  void paymentStartMovesTheOrderToAguardando() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);

    HttpResponse<String> response = pagar(pedidoId, cliente, UUID.randomUUID().toString(), CARTAO);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
    JsonNode body = json(response);
    assertThat(body.path("pedidoEstado").asString()).isEqualTo("AGUARDANDO");
    JsonNode pagamento = body.path("pagamento");
    UUID pagamentoId = UUID.fromString(pagamento.path("id").asString());
    assertThat(pagamento.path("estado").asString()).isEqualTo("PENDENTE");
    assertThat(pagamento.path("valor").decimalValue()).isEqualByComparingTo("370.00");
    Cobranca cobranca = cobrancaDe(pagamentoId);
    assertThat(pagamento.path("transacaoId").asString()).isEqualTo(cobranca.transacaoId());
    // The contract with the gateway: key and reference are the attempt, the webhook comes back.
    assertThat(cobranca.idempotencyKey()).isEqualTo(pagamentoId.toString());
    assertThat(cobranca.body().path("urlRetorno").asString()).isEqualTo(URL_RETORNO);
    assertThat(cobranca.body().path("valor").decimalValue()).isEqualByComparingTo("370.00");
    assertThat(cobranca.body().path("numeroCartao").asString()).isEqualTo(CARTAO);

    assertThat(estado(pedidoId)).isEqualTo("AGUARDANDO");
    assertThat(historico(pedidoId).getLast())
        .isEqualTo(new Linha("RESERVADO", "AGUARDANDO", true, "PAGAMENTO_INICIADO"));
    Mensagem ultima = outbox(pedidoId).getLast();
    assertThat(ultima.tipo()).isEqualTo("order.status-changed");
    assertThat(ultima.payload().path("motivo").asString()).isEqualTo("PAGAMENTO_INICIADO");
    assertThat(pagamento(pagamentoId)).isEqualTo(new Tentativa("PENDENTE", cobranca.transacaoId()));
    // The card number is not stored anywhere in the Checkout.
    assertThat(
            JDBC.sql("SELECT count(*) FROM pagamento WHERE pagamento::text LIKE :cartao")
                .param("cartao", "%" + CARTAO + "%")
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  void approvalWithinTheDeadlinePaysTheOrder() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);
    UUID pagamentoId = iniciar(pedidoId, cliente);

    HttpResponse<String> response = webhook(pagamentoId, "APROVADO", null);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(json(response).path("efeito").asString()).isEqualTo("APLICADO");
    assertThat(estado(pedidoId)).isEqualTo("PAGO");
    assertThat(pagamento(pagamentoId).estado()).isEqualTo("APROVADO");
    assertThat(historico(pedidoId).getLast())
        .isEqualTo(new Linha("AGUARDANDO", "PAGO", true, "PAGAMENTO_APROVADO"));
    Mensagem pago = outbox(pedidoId).getLast();
    assertThat(pago.tipo()).isEqualTo("order.paid");
    assertThat(Instant.parse(pago.payload().path("pagoEm").asString()))
        .isEqualTo(ultimaTransicao(pedidoId));
  }

  @Test
  void refusalGivesTheOrderBackAndAllowsANewAttempt() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);
    UUID primeira = iniciar(pedidoId, cliente);

    assertThat(webhook(primeira, "RECUSADO", "CARTAO_RECUSADO").statusCode()).isEqualTo(200);

    assertThat(estado(pedidoId)).isEqualTo("RESERVADO");
    assertThat(historico(pedidoId).getLast())
        .isEqualTo(new Linha("AGUARDANDO", "RESERVADO", true, "PAGAMENTO_RECUSADO"));
    assertThat(outbox(pedidoId).getLast().payload().path("motivo").asString())
        .isEqualTo("PAGAMENTO_RECUSADO");

    UUID segunda = iniciar(pedidoId, cliente);
    assertThat(estado(pedidoId)).isEqualTo("AGUARDANDO");
    webhook(segunda, "APROVADO", null);

    JsonNode tentativas = json(get(PEDIDOS + "/" + pedidoId, token(cliente))).path("pagamentos");
    assertThat(tentativas).hasSize(2);
    assertThat(tentativas.get(0).path("id").asString()).isEqualTo(primeira.toString());
    assertThat(tentativas.get(0).path("estado").asString()).isEqualTo("RECUSADO");
    assertThat(tentativas.get(0).path("motivoRecusa").asString()).isEqualTo("CARTAO_RECUSADO");
    assertThat(tentativas.get(1).path("estado").asString()).isEqualTo("APROVADO");
    assertThat(estado(pedidoId)).isEqualTo("PAGO");
  }

  @Test
  void startIsRefusedWithoutAnyTransition() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);
    final int cobrancas = COBRANCAS.size();

    // Another customer.
    assertThat(pagar(pedidoId, UUID.randomUUID(), key(), CARTAO).statusCode()).isEqualTo(404);
    // Invalid card numbers.
    assertThat(pagar(pedidoId, cliente, key(), "4111abc").statusCode()).isEqualTo(400);
    assertThat(pagar(pedidoId, cliente, key(), "41111").statusCode()).isEqualTo(400);
    assertThat(estado(pedidoId)).isEqualTo("RESERVADO");
    assertThat(historico(pedidoId)).hasSize(1);

    iniciar(pedidoId, cliente);
    HttpResponse<String> emAndamento = pagar(pedidoId, cliente, key(), CARTAO);
    assertThat(emAndamento.statusCode()).isEqualTo(409);
    assertThat(codigo(emAndamento)).isEqualTo("PAGAMENTO_EM_ANDAMENTO");
    assertThat(pagamentos(pedidoId)).isEqualTo(1);

    transicionar(pedidoId, MotivoTransicao.RESERVA_EXPIRADA);
    HttpResponse<String> expirado = pagar(pedidoId, cliente, key(), CARTAO);
    assertThat(expirado.statusCode()).isEqualTo(409);
    assertThat(codigo(expirado)).isEqualTo("PEDIDO_ENCERRADO");
    assertThat(COBRANCAS).hasSize(cobrancas + 1);
  }

  @Test
  void startTooCloseToTheDeadlineIsRefused() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente, Duration.ofSeconds(30));
    int cobrancas = COBRANCAS.size();

    HttpResponse<String> response = pagar(pedidoId, cliente, key(), CARTAO);

    assertThat(response.statusCode()).isEqualTo(409);
    assertThat(codigo(response)).isEqualTo("PRAZO_PAGAMENTO_ENCERRADO");
    assertThat(estado(pedidoId)).isEqualTo("RESERVADO");
    assertThat(historico(pedidoId)).hasSize(1);
    assertThat(pagamentos(pedidoId)).isZero();
    assertThat(COBRANCAS).hasSize(cobrancas);
  }

  // ---------------------------------------------------------------- gateway failures

  @Test
  void slowGatewayAnswersAfterTheTimeoutAndTheWebhookDecides() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);
    GATEWAY_MODE.set(Gateway.LENTO);
    long start = System.nanoTime();

    HttpResponse<String> response = pagar(pedidoId, cliente, key(), CARTAO);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_500));
    JsonNode pagamento = json(response).path("pagamento");
    UUID pagamentoId = UUID.fromString(pagamento.path("id").asString());
    assertThat(pagamento.path("estado").asString()).isEqualTo("PENDENTE");
    assertThat(pagamento.path("transacaoId").isNull()).isTrue();
    assertThat(estado(pedidoId)).isEqualTo("AGUARDANDO");

    String transacaoId = "t-" + UUID.randomUUID();
    assertThat(webhook(pagamentoId, transacaoId, "APROVADO", null, "w-" + UUID.randomUUID()))
        .extracting(HttpResponse::statusCode)
        .isEqualTo(200);

    assertThat(estado(pedidoId)).isEqualTo("PAGO");
    assertThat(pagamento(pagamentoId)).isEqualTo(new Tentativa("APROVADO", transacaoId));
  }

  @Test
  void gatewayErrorFailsTheAttemptAndReleasesTheKey() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);
    String key = key();
    GATEWAY_MODE.set(Gateway.ERRO);

    HttpResponse<String> falha = pagar(pedidoId, cliente, key, CARTAO);

    assertThat(falha.statusCode()).isEqualTo(502);
    assertThat(codigo(falha)).isEqualTo("PAGAMENTO_FALHOU");
    assertThat(estado(pedidoId)).isEqualTo("RESERVADO");
    assertThat(historico(pedidoId))
        .endsWith(
            new Linha("RESERVADO", "AGUARDANDO", true, "PAGAMENTO_INICIADO"),
            new Linha("AGUARDANDO", "RESERVADO", true, "PAGAMENTO_FALHOU"));
    assertThat(outbox(pedidoId).getLast().payload().path("motivo").asString())
        .isEqualTo("PAGAMENTO_FALHOU");
    assertThat(estadosDosPagamentos(pedidoId)).containsExactly("FALHA");

    GATEWAY_MODE.set(Gateway.ACEITA);
    HttpResponse<String> novaTentativa = pagar(pedidoId, cliente, key, CARTAO);

    assertThat(novaTentativa.statusCode()).isEqualTo(202);
    assertThat(novaTentativa.headers().firstValue("Idempotent-Replayed")).isEmpty();
    assertThat(estadosDosPagamentos(pedidoId)).containsExactly("FALHA", "PENDENTE");
  }

  @Test
  void openCircuitRefusesWithoutTransitionAndClosesAfterTheWait() throws Exception {
    GATEWAY_MODE.set(Gateway.ERRO);
    for (int i = 0; i < 2; i++) {
      UUID cliente = UUID.randomUUID();
      assertThat(pagar(pedido(cliente), cliente, key(), CARTAO).statusCode()).isEqualTo(502);
    }
    assertThat(CIRCUIT_BREAKER.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);
    String key = key();
    int cobrancas = COBRANCAS.size();

    HttpResponse<String> aberto = pagar(pedidoId, cliente, key, CARTAO);

    assertThat(aberto.statusCode()).isEqualTo(503);
    assertThat(codigo(aberto)).isEqualTo("GATEWAY_PAGAMENTO_INDISPONIVEL");
    assertThat(COBRANCAS).hasSize(cobrancas);
    assertThat(estado(pedidoId)).isEqualTo("RESERVADO");
    assertThat(historico(pedidoId)).hasSize(1);
    assertThat(pagamentos(pedidoId)).isZero();

    GATEWAY_MODE.set(Gateway.ACEITA);
    Thread.sleep(CIRCUITO_ABERTO.plusMillis(200).toMillis());
    HttpResponse<String> fechado = pagar(pedidoId, cliente, key, CARTAO);

    assertThat(fechado.statusCode()).as(fechado.body()).isEqualTo(202);
    assertThat(CIRCUIT_BREAKER.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    assertThat(estado(pedidoId)).isEqualTo("AGUARDANDO");
  }

  // ---------------------------------------------------------------- webhook

  @Test
  void sameWebhookTwiceHasOneEffect() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);
    UUID pagamentoId = iniciar(pedidoId, cliente);
    String transacaoId = cobrancaDe(pagamentoId).transacaoId();
    String webhookId = "w-" + UUID.randomUUID();

    HttpResponse<String> primeira = webhook(pagamentoId, transacaoId, "APROVADO", null, webhookId);
    HttpResponse<String> segunda = webhook(pagamentoId, transacaoId, "APROVADO", null, webhookId);

    assertThat(primeira.statusCode()).isEqualTo(200);
    assertThat(segunda.statusCode()).isEqualTo(200);
    assertThat(json(segunda).path("efeito").asString()).isEqualTo("REPETIDO");
    assertThat(historico(pedidoId)).filteredOn(linha -> linha.destino().equals("PAGO")).hasSize(1);
    assertThat(outbox(pedidoId)).filteredOn(m -> m.tipo().equals("order.paid")).hasSize(1);
    assertThat(
            JDBC.sql(
                    "SELECT count(*) FROM evento_processado WHERE evento_id = :id"
                        + " AND consumidor = 'checkout' AND origem = 'webhook'")
                .param("id", webhookId)
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  void webhookWithoutValidSignatureIsUnauthorized() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);
    UUID pagamentoId = iniciar(pedidoId, cliente);
    String webhookId = "w-" + UUID.randomUUID();
    byte[] body =
        webhookBody(
            webhookId, cobrancaDe(pagamentoId).transacaoId(), pagamentoId, "APROVADO", null);
    String outroSegredo = new WebhookSignature("outro-segredo-de-teste-com-32-bytes!").sign(body);

    HttpResponse<String> assinaturaErrada = postWebhook(body, outroSegredo);
    HttpResponse<String> semAssinatura = postWebhook(body, null);

    assertThat(assinaturaErrada.statusCode()).isEqualTo(401);
    assertThat(semAssinatura.statusCode()).isEqualTo(401);
    assertThat(estado(pedidoId)).isEqualTo("AGUARDANDO");
    assertThat(pagamento(pagamentoId).estado()).isEqualTo("PENDENTE");
    assertThat(
            JDBC.sql("SELECT count(*) FROM evento_processado WHERE evento_id = :id")
                .param("id", webhookId)
                .query(Long.class)
                .single())
        .isZero();
    // The same body, correctly signed and still without any token, is accepted.
    assertThat(postWebhook(body, SIGNATURE.sign(body)).statusCode()).isEqualTo(200);
    assertThat(estado(pedidoId)).isEqualTo("PAGO");
  }

  @Test
  void webhookOfAnUnknownPaymentHasNoEffect() throws Exception {
    HttpResponse<String> response =
        webhook(
            UUID.randomUUID(),
            "t-" + UUID.randomUUID(),
            "APROVADO",
            null,
            "w-" + UUID.randomUUID());

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(json(response).path("efeito").asString()).isEqualTo("DESCONHECIDO");
  }

  // ---------------------------------------------------------------- late approval and refund

  @Test
  void lateApprovalIsRejectedAndRefundedByTheWorker() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);
    UUID pagamentoId = iniciar(pedidoId, cliente);
    final String transacaoId = cobrancaDe(pagamentoId).transacaoId();
    CLOCK.advance(Duration.ofMinutes(10).minusSeconds(5));

    HttpResponse<String> response = webhook(pagamentoId, "APROVADO", null);

    assertThat(json(response).path("efeito").asString()).isEqualTo("ESTORNO_PENDENTE");
    assertThat(estado(pedidoId)).isEqualTo("AGUARDANDO");
    assertThat(historico(pedidoId).getLast())
        .isEqualTo(new Linha("AGUARDANDO", "PAGO", false, "PAGAMENTO_APROVADO"));
    assertThat(outbox(pedidoId)).noneMatch(m -> m.tipo().equals("order.paid"));
    assertThat(pagamento(pagamentoId)).isEqualTo(new Tentativa("ESTORNO_PENDENTE", transacaoId));

    // The gateway is down on the first run: the refund stays pending.
    ESTORNO_STATUS.set(500);
    ESTORNO_SERVICE.estornarPendentes();
    assertThat(pagamento(pagamentoId).estado()).isEqualTo("ESTORNO_PENDENTE");

    ESTORNO_STATUS.set(200);
    ESTORNO_SERVICE.estornarPendentes();

    assertThat(pagamento(pagamentoId).estado()).isEqualTo("ESTORNADO");
    List<Estorno> pedidos =
        ESTORNOS.stream().filter(e -> e.transacaoId().equals(transacaoId)).toList();
    assertThat(pedidos).hasSize(2);
    assertThat(pedidos).extracting(Estorno::idempotencyKey).containsOnly("estorno-" + pagamentoId);
  }

  @Test
  void approvalOfAnExpiredOrderIsRefunded() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);
    UUID pagamentoId = iniciar(pedidoId, cliente);
    transicionar(pedidoId, MotivoTransicao.RESERVA_EXPIRADA);

    HttpResponse<String> response = webhook(pagamentoId, "APROVADO", null);

    assertThat(json(response).path("efeito").asString()).isEqualTo("ESTORNO_PENDENTE");
    assertThat(estado(pedidoId)).isEqualTo("EXPIRADO");
    assertThat(historico(pedidoId).getLast())
        .isEqualTo(new Linha("EXPIRADO", "PAGO", false, "PAGAMENTO_APROVADO"));
    assertThat(pagamento(pagamentoId).estado()).isEqualTo("ESTORNO_PENDENTE");
  }

  // ---------------------------------------------------------------- Idempotency-Key

  @Test
  void paymentWithoutKeyIsBadRequest() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);
    int cobrancas = COBRANCAS.size();

    HttpResponse<String> response = pagar(pedidoId, cliente, null, CARTAO);

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(codigo(response)).isEqualTo("IDEMPOTENCY_KEY_AUSENTE");
    assertThat(estado(pedidoId)).isEqualTo("RESERVADO");
    assertThat(COBRANCAS).hasSize(cobrancas);
  }

  @Test
  void repetitionBeforeTheWebhookReplaysTheAnswer() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = pedido(cliente);
    String key = key();
    HttpResponse<String> primeira = pagar(pedidoId, cliente, key, CARTAO);
    int cobrancas = COBRANCAS.size();

    HttpResponse<String> repeticao = pagar(pedidoId, cliente, key, CARTAO);

    assertThat(repeticao.statusCode()).isEqualTo(202);
    assertThat(repeticao.headers().firstValue("Idempotent-Replayed")).hasValue("true");
    assertThat(json(repeticao)).isEqualTo(json(primeira));
    assertThat(pagamentos(pedidoId)).isEqualTo(1);
    assertThat(COBRANCAS).hasSize(cobrancas);

    UUID outroPedido = pedido(cliente);
    HttpResponse<String> outro = pagar(outroPedido, cliente, key, CARTAO);
    assertThat(outro.statusCode()).isEqualTo(422);
    assertThat(codigo(outro)).isEqualTo("IDEMPOTENCY_KEY_REUSADA");
    assertThat(estado(outroPedido)).isEqualTo("RESERVADO");
  }

  @Test
  void migrationsCreateThePaymentTable() {
    List<String> versions =
        JDBC.sql("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank")
            .query(String.class)
            .list();

    assertThat(versions).contains("6");
  }

  // ---------------------------------------------------------------- fixtures

  enum Gateway {
    ACEITA,
    ERRO,
    LENTO
  }

  record Cobranca(String idempotencyKey, JsonNode body, String transacaoId) {}

  record Estorno(String transacaoId, String idempotencyKey) {}

  record Linha(String origem, String destino, boolean aceita, String motivo) {}

  record Mensagem(String tipo, JsonNode payload) {}

  record Tentativa(String estado, String transacaoId) {}

  /** Starts a payment that the gateway accepts and returns the id of the attempt. */
  static UUID iniciar(UUID pedidoId, UUID cliente) throws Exception {
    HttpResponse<String> response = pagar(pedidoId, cliente, key(), CARTAO);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
    return UUID.fromString(json(response).path("pagamento").path("id").asString());
  }

  /**
   * Starts a payment one millisecond after the previous step, so that the history and the attempts
   * have a clear order (the clock of the service only moves when the test moves it).
   */
  static HttpResponse<String> pagar(UUID pedidoId, UUID cliente, String key, String cartao)
      throws Exception {
    CLOCK.advance(Duration.ofMillis(1));
    HttpRequest.Builder request =
        request(PEDIDOS + "/" + pedidoId + "/pagamentos", token(cliente))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{\"numeroCartao\":\"" + cartao + "\"}"));
    if (key != null) {
      request.header("Idempotency-Key", key);
    }
    return send(request);
  }

  /** A signed webhook for an attempt whose charge the fake gateway accepted. */
  static HttpResponse<String> webhook(UUID pagamentoId, String estado, String motivo)
      throws Exception {
    return webhook(
        pagamentoId,
        cobrancaDe(pagamentoId).transacaoId(),
        estado,
        motivo,
        "w-" + UUID.randomUUID());
  }

  static HttpResponse<String> webhook(
      UUID pagamentoId, String transacaoId, String estado, String motivo, String webhookId)
      throws Exception {
    CLOCK.advance(Duration.ofMillis(1));
    byte[] body = webhookBody(webhookId, transacaoId, pagamentoId, estado, motivo);
    return postWebhook(body, SIGNATURE.sign(body));
  }

  static byte[] webhookBody(
      String webhookId, String transacaoId, UUID referencia, String estado, String motivo) {
    String json =
        """
        {"webhookId":"%s","transacaoId":"%s","referencia":"%s","estado":"%s","motivo":%s,
         "valor":370.00,"ocorridoEm":"%s"}
        """;
    return json.formatted(
            webhookId,
            transacaoId,
            referencia,
            estado,
            motivo == null ? "null" : "\"" + motivo + "\"",
            CLOCK.instant())
        .getBytes(StandardCharsets.UTF_8);
  }

  /** Posts a webhook as the gateway does: no token, the signature header when given. */
  static HttpResponse<String> postWebhook(byte[] body, String signature) throws Exception {
    HttpRequest.Builder request =
        request(WEBHOOK, null)
            .header("Content-Type", "application/json")
            .header("X-Webhook-Id", "w")
            .POST(HttpRequest.BodyPublishers.ofByteArray(body));
    if (signature != null) {
      request.header("X-Webhook-Assinatura", signature);
    }
    return send(request);
  }

  static Cobranca cobrancaDe(UUID pagamentoId) {
    return COBRANCAS.stream()
        .filter(cobranca -> cobranca.idempotencyKey().equals(pagamentoId.toString()))
        .findFirst()
        .orElseThrow();
  }

  static void transicionar(UUID pedidoId, MotivoTransicao motivo) {
    CLOCK.advance(Duration.ofMillis(1));
    PEDIDO_SERVICE.transicionar(pedidoId, motivo);
  }

  static String key() {
    return UUID.randomUUID().toString();
  }

  static String codigo(HttpResponse<String> response) {
    return json(response).path("codigo").asString();
  }

  static String estado(UUID pedidoId) {
    return JDBC.sql("SELECT estado FROM pedido WHERE id = :id")
        .param("id", pedidoId)
        .query(String.class)
        .single();
  }

  static long pagamentos(UUID pedidoId) {
    return JDBC.sql("SELECT count(*) FROM pagamento WHERE pedido_id = :id")
        .param("id", pedidoId)
        .query(Long.class)
        .single();
  }

  static List<String> estadosDosPagamentos(UUID pedidoId) {
    return JDBC.sql("SELECT estado FROM pagamento WHERE pedido_id = :id ORDER BY iniciado_em, id")
        .param("id", pedidoId)
        .query(String.class)
        .list();
  }

  static Tentativa pagamento(UUID pagamentoId) {
    return JDBC.sql("SELECT estado, gateway_transacao_id FROM pagamento WHERE id = :id")
        .param("id", pagamentoId)
        .query(
            (row, rowNumber) ->
                new Tentativa(row.getString("estado"), row.getString("gateway_transacao_id")))
        .single();
  }

  static List<Linha> historico(UUID pedidoId) {
    return JDBC.sql(
            """
            SELECT estado_origem, estado_destino, aceita, motivo FROM historico_pedido
            WHERE pedido_id = :id ORDER BY ocorrido_em, id
            """)
        .param("id", pedidoId)
        .query(
            (row, rowNumber) ->
                new Linha(
                    row.getString("estado_origem"),
                    row.getString("estado_destino"),
                    row.getBoolean("aceita"),
                    row.getString("motivo")))
        .list();
  }

  static Instant ultimaTransicao(UUID pedidoId) {
    return JDBC.sql(
            "SELECT max(ocorrido_em) FROM historico_pedido WHERE pedido_id = :id AND aceita")
        .param("id", pedidoId)
        .query(OffsetDateTime.class)
        .single()
        .toInstant();
  }

  static List<Mensagem> outbox(UUID pedidoId) {
    return JDBC.sql(
            """
            SELECT tipo_evento, payload::text AS payload FROM outbox
            WHERE agregado_id = :id ORDER BY sequencia
            """)
        .param("id", pedidoId)
        .query(
            (row, rowNumber) ->
                new Mensagem(row.getString("tipo_evento"), JSON.readTree(row.getString("payload"))))
        .list();
  }

  /** An order RESERVADO of the customer, for a reservation valid 10 minutes from now. */
  static UUID pedido(UUID cliente) throws Exception {
    return pedido(cliente, Duration.ofMinutes(10));
  }

  /** An order RESERVADO of the customer, created through the API from a fake reservation. */
  static UUID pedido(UUID cliente, Duration validade) throws Exception {
    UUID reservaId = UUID.randomUUID();
    UUID eventoId = UUID.randomUUID();
    UUID setorNumerado = UUID.randomUUID();
    UUID setorPista = UUID.randomUUID();
    Instant criadaEm = CLOCK.instant();
    INVENTARIO_ROUTES.put(
        "/api/inventario/reservas/" + reservaId,
        """
        {"id":"%s","eventoId":"%s","estado":"ATIVA","criadaEm":"%s","expiraEm":"%s",
         "itens":[{"setorId":"%s","assentoId":"%s","precoUnitario":250.00},
                  {"setorId":"%s","assentoId":null,"precoUnitario":120.00}]}
        """
            .formatted(
                reservaId,
                eventoId,
                criadaEm,
                criadaEm.plus(validade),
                setorNumerado,
                UUID.randomUUID(),
                setorPista));
    INVENTARIO_ROUTES.put(
        "/api/inventario/catalogo/eventos/" + eventoId,
        """
        {"evento":{"id":"%s","nome":"Festival de Verão","dataHora":"2027-01-15T22:00:00Z",
                   "local":"Arena Porto Alegre"},
         "setores":[{"id":"%s","nome":"Cadeira"},{"id":"%s","nome":"Pista"}]}
        """
            .formatted(eventoId, setorNumerado, setorPista));
    HttpResponse<String> response =
        send(
            request(PEDIDOS, token(cliente))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", key())
                .POST(
                    HttpRequest.BodyPublishers.ofString("{\"reservaId\":\"" + reservaId + "\"}")));
    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    return UUID.fromString(json(response).path("id").asString());
  }

  // ---------------------------------------------------------------- HTTP and tokens

  static HttpResponse<String> get(String path, String token) throws Exception {
    return send(request(path, token).GET());
  }

  static HttpRequest.Builder request(String path, String token) {
    String port = SERVICE.getEnvironment().getProperty("local.server.port");
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return request;
  }

  static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
    return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  static JsonNode json(HttpResponse<String> response) {
    return JSON.readTree(response.body());
  }

  static String token(UUID sub) throws Exception {
    Instant now = Instant.now();
    JWTClaimsSet claims =
        new JWTClaimsSet.Builder()
            .issuer(ISSUER)
            .subject(sub.toString())
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))))
            .claim("realm_access", Map.of("roles", List.of("CLIENTE")))
            .claim("name", "Maria Silva")
            .claim("email", "maria@example.com")
            .build();
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(REALM_KEY.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(REALM_KEY));
    return jwt.serialize();
  }

  static HttpServer jwksServer(RSAKey key) throws IOException {
    byte[] jwks = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
    HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext("/certs", exchange -> answer(exchange, 200, jwks));
    server.start();
    return server;
  }

  /** The Inventário: answers each path registered in INVENTARIO_ROUTES, 404 otherwise. */
  static HttpServer inventarioServer() throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String body = INVENTARIO_ROUTES.get(exchange.getRequestURI().getPath());
          answer(
              exchange,
              body == null ? 404 : 200,
              (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8));
        });
    server.setExecutor(Executors.newFixedThreadPool(4));
    server.start();
    return server;
  }

  /**
   * The payment gateway: records every charge and refund and answers as GATEWAY_MODE and
   * ESTORNO_STATUS say. A slow charge answers after three times the timeout of the client.
   */
  static HttpServer gatewayServer() throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/api/simulador-pagamento/cobrancas",
        exchange -> {
          String path = exchange.getRequestURI().getPath();
          String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
          byte[] request = exchange.getRequestBody().readAllBytes();
          if (path.endsWith("/estornos")) {
            String transacaoId = path.split("/")[4];
            ESTORNOS.add(new Estorno(transacaoId, key));
            answer(exchange, ESTORNO_STATUS.get(), "{}".getBytes(StandardCharsets.UTF_8));
            return;
          }
          // Time passes while the gateway works: the answer is applied after the start.
          CLOCK.advance(Duration.ofMillis(1));
          Gateway mode = GATEWAY_MODE.get();
          String transacaoId = "t-" + UUID.randomUUID();
          COBRANCAS.add(
              new Cobranca(
                  key,
                  JSON.readTree(new String(request, StandardCharsets.UTF_8)),
                  mode == Gateway.ACEITA ? transacaoId : null));
          if (mode == Gateway.ERRO) {
            answer(
                exchange, 500, "{\"codigo\":\"FALHA_SIMULADA\"}".getBytes(StandardCharsets.UTF_8));
            return;
          }
          if (mode == Gateway.LENTO) {
            sleep(TIMEOUT.multipliedBy(3));
          }
          answer(
              exchange,
              202,
              ("{\"transacaoId\":\"" + transacaoId + "\",\"estado\":\"PENDENTE\"}")
                  .getBytes(StandardCharsets.UTF_8));
        });
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    server.start();
    return server;
  }

  static void answer(HttpExchange exchange, int status, byte[] body) throws IOException {
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, body.length);
    exchange.getResponseBody().write(body);
    exchange.close();
  }

  static void sleep(Duration duration) {
    try {
      Thread.sleep(duration);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
