package br.pucrs.eventflow.checkout.gatewaypagamento;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.checkout.application.GatewayPagamento;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The HTTP client of the payment gateway against a local server (US-30, design D8 and D11). */
class HttpGatewayPagamentoTest {

  static final String URL_RETORNO = "http://checkout:8083/internal/webhooks/pagamentos";
  static final String CARTAO = "4111111111111111";

  final JsonMapper json = JsonMapper.builder().build();
  final Map<String, Answer> answers = new ConcurrentHashMap<>();
  final List<Received> received = new CopyOnWriteArrayList<>();
  final HttpServer server = server();
  final CircuitBreaker circuitBreaker =
      CircuitBreaker.of(
          "test",
          CircuitBreakerConfig.custom()
              .slidingWindowSize(4)
              .minimumNumberOfCalls(2)
              .failureRateThreshold(50)
              .waitDurationInOpenState(Duration.ofMillis(300))
              .permittedNumberOfCallsInHalfOpenState(1)
              .build());
  final HttpGatewayPagamento gateway = gateway("http://localhost:" + server.getAddress().getPort());

  @AfterEach
  void stop() {
    server.stop(0);
  }

  @Test
  void acceptedChargeGivesTheTransactionAndSendsTheContract() {
    answer(202, "{\"transacaoId\":\"t-1\",\"estado\":\"PENDENTE\",\"valor\":370.00}", 0);
    UUID pagamento = UUID.randomUUID();

    GatewayPagamento.ResultadoCobranca resultado =
        gateway.cobrar(new GatewayPagamento.Cobranca(pagamento, new BigDecimal("370.00"), CARTAO));

    assertThat(resultado).isEqualTo(new GatewayPagamento.Aceita("t-1"));
    Received request = received.getFirst();
    assertThat(request.path()).isEqualTo("/api/simulador-pagamento/cobrancas");
    assertThat(request.idempotencyKey()).isEqualTo(pagamento.toString());
    JsonNode body = json.readTree(request.body());
    assertThat(body.path("referencia").asString()).isEqualTo(pagamento.toString());
    assertThat(body.path("valor").decimalValue()).isEqualByComparingTo("370.00");
    assertThat(body.path("numeroCartao").asString()).isEqualTo(CARTAO);
    assertThat(body.path("urlRetorno").asString()).isEqualTo(URL_RETORNO);
    assertThat(circuitBreaker.getMetrics().getNumberOfSuccessfulCalls()).isEqualTo(1);
  }

  @Test
  void serverErrorFailsAndCountsForTheCircuit() {
    answer(500, "{\"codigo\":\"FALHA_SIMULADA\"}", 0);

    assertThat(cobrar()).isInstanceOf(GatewayPagamento.Falhou.class);
    assertThat(circuitBreaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
  }

  @Test
  void clientErrorFailsWithoutCountingForTheCircuit() {
    answer(400, "{\"codigo\":\"COBRANCA_INVALIDA\"}", 0);

    assertThat(cobrar()).isInstanceOf(GatewayPagamento.Falhou.class);
    assertThat(circuitBreaker.getMetrics().getNumberOfFailedCalls()).isZero();
  }

  @Test
  void slowAnswerTimesOutWithoutResult() {
    answer(202, "{\"transacaoId\":\"t-1\"}", 2_000);
    long start = System.nanoTime();

    GatewayPagamento.ResultadoCobranca resultado = cobrar();

    assertThat(resultado).isInstanceOf(GatewayPagamento.SemResposta.class);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_500));
    assertThat(circuitBreaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
  }

  @Test
  void refusedConnectionIsNotSent() throws IOException {
    HttpGatewayPagamento closed = gateway("http://localhost:" + freePort());

    assertThat(closed.cobrar(cobranca())).isInstanceOf(GatewayPagamento.NaoEnviada.class);
  }

  @Test
  void openCircuitRefusesWithoutCallingAndClosesAfterTheWait() throws Exception {
    answer(500, "{}", 0);
    cobrar();
    cobrar();

    assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    assertThat(gateway.aceitaChamadas()).isFalse();
    int calls = received.size();
    assertThat(cobrar()).isInstanceOf(GatewayPagamento.NaoEnviada.class);
    assertThat(received).hasSize(calls);

    Thread.sleep(400);
    answer(202, "{\"transacaoId\":\"t-2\"}", 0);
    assertThat(gateway.aceitaChamadas()).isTrue();
    assertThat(cobrar()).isEqualTo(new GatewayPagamento.Aceita("t-2"));
    assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
  }

  @Test
  void refundIsConfirmedOnlyByOk() throws IOException {
    answer(200, "{\"estado\":\"ESTORNADO\"}", 0);
    assertThat(gateway.estornar("t-1", "estorno-1")).isTrue();
    Received request = received.getFirst();
    assertThat(request.path()).isEqualTo("/api/simulador-pagamento/cobrancas/t-1/estornos");
    assertThat(request.idempotencyKey()).isEqualTo("estorno-1");

    answer(409, "{\"codigo\":\"COBRANCA_NAO_ESTORNAVEL\"}", 0);
    assertThat(gateway.estornar("t-1", "estorno-1")).isFalse();
    assertThat(gateway("http://localhost:" + freePort()).estornar("t-1", "k")).isFalse();
  }

  GatewayPagamento.ResultadoCobranca cobrar() {
    return gateway.cobrar(cobranca());
  }

  static GatewayPagamento.Cobranca cobranca() {
    return new GatewayPagamento.Cobranca(UUID.randomUUID(), BigDecimal.TEN, CARTAO);
  }

  HttpGatewayPagamento gateway(String url) {
    return new HttpGatewayPagamento(
        url, URL_RETORNO, Duration.ofMillis(500), Duration.ofMillis(500), circuitBreaker);
  }

  void answer(int status, String body, long delayMs) {
    answers.put("any", new Answer(status, body, delayMs));
  }

  HttpServer server() {
    try {
      HttpServer http = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
      http.createContext(
          "/",
          exchange -> {
            String body =
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(
                new Received(
                    exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Idempotency-Key"),
                    body));
            Answer answer = answers.getOrDefault("any", new Answer(500, "{}", 0));
            try {
              Thread.sleep(answer.delayMs());
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(answer.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
          });
      http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
      http.start();
      return http;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  static int freePort() throws IOException {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }

  record Answer(int status, String body, long delayMs) {}

  record Received(String path, String idempotencyKey, String body) {}
}
