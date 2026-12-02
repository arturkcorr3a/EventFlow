package br.pucrs.eventflow.simulador;

import static br.pucrs.eventflow.simulador.SimulatorClient.COBRANCAS;
import static br.pucrs.eventflow.simulador.SimulatorClient.CONFIGURACAO;
import static br.pucrs.eventflow.simulador.SimulatorClient.cobranca;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

/**
 * Scenarios of the simulador-pagamento spec through the HTTP API, with a local server standing for
 * the Checkout webhook controller. Delays are short so the suite stays fast.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "simulator.response-delay=300ms",
      "simulator.webhook-delay=50ms",
      "simulator.webhook-retry-interval=50ms",
      "simulator.webhook-max-attempts=3",
      "simulator.webhook-timeout=1s",
      "PAGAMENTO_WEBHOOK_SECRET=segredo-de-teste-com-mais-de-32-bytes"
    })
class SimuladorApiTest {

  private static final String APROVADO = "4111111111111111";
  private static final String RECUSADO = "4000000000000002";
  private static final String SALDO_INSUFICIENTE = "4000000000009995";
  private static final String ATRASO = "4000000000000036";
  private static final String ERRO = "4000000000000119";
  private static final Duration QUIET = Duration.ofMillis(300);

  private static final WebhookReceiver RECEIVER = newReceiver();

  @LocalServerPort int port;

  SimulatorClient client;

  @BeforeEach
  void setUp() {
    client = new SimulatorClient(port);
  }

  @AfterEach
  void restoreConfiguration() {
    client.delete(CONFIGURACAO);
  }

  @AfterAll
  static void stopReceiver() {
    RECEIVER.close();
  }

  @Nested
  class ChargeCreation {

    @Test
    void chargeIsAccepted() {
      HttpResponse<String> response = criar(key(), "pag-1", APROVADO, RECEIVER.newEndpoint());

      assertThat(response.statusCode()).isEqualTo(202);
      JsonNode body = client.json(response);
      String transacaoId = body.path("transacaoId").asString();
      assertThat(UUID.fromString(transacaoId)).isNotNull();
      assertThat(body.path("estado").asString()).isEqualTo("PENDENTE");
      assertThat(body.path("cartaoFinal").asString()).isEqualTo("1111");
      assertThat(body.path("referencia").asString()).isEqualTo("pag-1");
      assertThat(body.path("valor").decimalValue()).isEqualByComparingTo("150.00");
      assertThat(response.headers().firstValue("Location")).contains(COBRANCAS + "/" + transacaoId);
      assertThat(response.headers().firstValue("Idempotent-Replayed")).isEmpty();
    }

    @Test
    void invalidFieldsAreRejected() {
      HttpResponse<String> response =
          client.criar(
              key(),
              "{\"referencia\": \"pag-1\", \"valor\": 0, \"numeroCartao\": \"4111abc\","
                  + " \"urlRetorno\": \"/webhook\"}");

      assertThat(response.statusCode()).isEqualTo(400);
      JsonNode body = client.json(response);
      assertThat(body.path("codigo").asString()).isEqualTo("COBRANCA_INVALIDA");
      assertThat(body.path("campos").values())
          .extracting(JsonNode::asString)
          .containsExactly("valor", "numeroCartao", "urlRetorno");
    }

    @Test
    void malformedBodyIsRejected() {
      HttpResponse<String> response = client.criar(key(), "{not json");

      assertThat(response.statusCode()).isEqualTo(400);
      assertThat(client.json(response).path("codigo").asString()).isEqualTo("REQUISICAO_INVALIDA");
    }
  }

  @Nested
  class ResultByTestCard {

    @Test
    void approvedCard() {
      JsonNode webhook = webhookOf(APROVADO);

      assertThat(webhook.path("estado").asString()).isEqualTo("APROVADO");
      assertThat(webhook.path("motivo").isNull()).isTrue();
    }

    @Test
    void declinedCard() {
      JsonNode webhook = webhookOf(RECUSADO);

      assertThat(webhook.path("estado").asString()).isEqualTo("RECUSADO");
      assertThat(webhook.path("motivo").asString()).isEqualTo("CARTAO_RECUSADO");
    }

    @Test
    void insufficientFundsCard() {
      JsonNode webhook = webhookOf(SALDO_INSUFICIENTE);

      assertThat(webhook.path("estado").asString()).isEqualTo("RECUSADO");
      assertThat(webhook.path("motivo").asString()).isEqualTo("SALDO_INSUFICIENTE");
    }

    @Test
    void delayCard() {
      URI endpoint = RECEIVER.newEndpoint();
      long start = System.nanoTime();

      HttpResponse<String> response = criar(key(), "pag-1", ATRASO, endpoint);

      assertThat(response.statusCode()).isEqualTo(202);
      assertThat(Duration.ofNanos(System.nanoTime() - start))
          .isGreaterThanOrEqualTo(Duration.ofMillis(300));
      assertThat(firstWebhook(endpoint).path("estado").asString()).isEqualTo("APROVADO");
    }

    @Test
    void errorCard() {
      URI endpoint = RECEIVER.newEndpoint();

      HttpResponse<String> response = criar(key(), "pag-1", ERRO, endpoint);

      assertThat(response.statusCode()).isEqualTo(500);
      assertThat(client.json(response).path("codigo").asString()).isEqualTo("FALHA_SIMULADA");
      await().during(QUIET).until(() -> RECEIVER.receivedBy(endpoint).isEmpty());
    }

    @Test
    void unknownCardApproves() {
      assertThat(webhookOf("5555555555554444").path("estado").asString()).isEqualTo("APROVADO");
    }
  }

  @Nested
  class Configuration {

    @Test
    void forcedModeIgnoresTheCard() {
      client.put(CONFIGURACAO, "{\"modo\": \"ERRO\"}");

      HttpResponse<String> response = criar(key(), "pag-1", APROVADO, RECEIVER.newEndpoint());

      assertThat(response.statusCode()).isEqualTo(500);
      assertThat(client.json(response).path("codigo").asString()).isEqualTo("FALHA_SIMULADA");
    }

    @Test
    void forcedDeclinedMode() {
      client.put(CONFIGURACAO, "{\"modo\": \"RECUSADO\"}");

      JsonNode webhook = webhookOf(APROVADO);

      assertThat(webhook.path("estado").asString()).isEqualTo("RECUSADO");
      assertThat(webhook.path("motivo").asString()).isEqualTo("CARTAO_RECUSADO");
    }

    @Test
    void configurableDelay() {
      client.put(CONFIGURACAO, "{\"modo\": \"ATRASO\", \"atrasoRespostaMs\": 400}");
      long start = System.nanoTime();

      HttpResponse<String> response = criar(key(), "pag-1", APROVADO, RECEIVER.newEndpoint());

      assertThat(response.statusCode()).isEqualTo(202);
      assertThat(Duration.ofNanos(System.nanoTime() - start))
          .isGreaterThanOrEqualTo(Duration.ofMillis(400));
    }

    @Test
    void omittedFieldsTakeTheDefaults() {
      client.put(CONFIGURACAO, "{\"modo\": \"ATRASO\", \"atrasoRespostaMs\": 50}");

      HttpResponse<String> response = client.put(CONFIGURACAO, "{\"modo\": \"recusado\"}");

      assertThat(response.statusCode()).isEqualTo(200);
      assertConfiguration(client.json(response), "RECUSADO", 300, 50);
      assertConfiguration(client.json(client.get(CONFIGURACAO)), "RECUSADO", 300, 50);
    }

    @Test
    void invalidConfigurationIsRejected() {
      client.put(CONFIGURACAO, "{\"modo\": \"RECUSADO\"}");

      for (String body :
          List.of(
              "{\"modo\": \"LENTO\"}",
              "{\"atrasoRespostaMs\": -1}",
              "{\"atrasoWebhookMs\": 120001}")) {
        HttpResponse<String> response = client.put(CONFIGURACAO, body);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(client.json(response).path("codigo").asString())
            .isEqualTo("CONFIGURACAO_INVALIDA");
      }
      assertConfiguration(client.json(client.get(CONFIGURACAO)), "RECUSADO", 300, 50);
    }

    @Test
    void deleteRestoresTheInitialConfiguration() {
      client.put(CONFIGURACAO, "{\"modo\": \"ERRO\", \"atrasoRespostaMs\": 10}");

      HttpResponse<String> response = client.delete(CONFIGURACAO);

      assertThat(response.statusCode()).isEqualTo(200);
      assertConfiguration(client.json(response), "CARTAO", 300, 50);
      assertConfiguration(client.json(client.get(CONFIGURACAO)), "CARTAO", 300, 50);
    }
  }

  @Nested
  class AsyncWebhook {

    @Test
    void webhookArrivesAfterTheAnswer() {
      client.put(CONFIGURACAO, "{\"atrasoWebhookMs\": 200}");
      URI endpoint = RECEIVER.newEndpoint();

      HttpResponse<String> response = criar(key(), "pag-webhook", APROVADO, endpoint);
      Instant answeredAt = Instant.now();

      await().until(() -> RECEIVER.receivedBy(endpoint).size() == 1);
      WebhookReceiver.Received received = RECEIVER.receivedBy(endpoint).getFirst();
      assertThat(received.at()).isAfterOrEqualTo(answeredAt);
      JsonNode body = client.json(received.body());
      assertThat(body.path("transacaoId").asString())
          .isEqualTo(client.json(response).path("transacaoId").asString());
      assertThat(body.path("referencia").asString()).isEqualTo("pag-webhook");
      assertThat(body.path("valor").decimalValue()).isEqualByComparingTo("150.00");
      assertThat(body.path("ocorridoEm").asString()).isNotBlank();
      assertThat(received.webhookId()).isEqualTo(body.path("webhookId").asString());
      assertThat(received.attempt()).isEqualTo("1");
      assertThat(received.signature()).startsWith("sha256=").hasSize("sha256=".length() + 64);
    }

    @Test
    void lookupShowsTheFinalState() {
      URI endpoint = RECEIVER.newEndpoint();
      String transacaoId = transacaoId(criar(key(), "pag-1", RECUSADO, endpoint));

      await().until(() -> RECEIVER.receivedBy(endpoint).size() == 1);
      await().until(() -> consulta(transacaoId).path("webhook").path("entregue").asBoolean());

      JsonNode cobranca = consulta(transacaoId);
      assertThat(cobranca.path("estado").asString()).isEqualTo("RECUSADO");
      assertThat(cobranca.path("motivo").asString()).isEqualTo("CARTAO_RECUSADO");
      assertThat(cobranca.path("concluidaEm").asString()).isNotBlank();
      assertThat(cobranca.path("webhook").path("ultimoStatusHttp").asInt()).isEqualTo(200);
    }
  }

  @Nested
  class WebhookRepetition {

    @Test
    void failedDeliveryIsRetried() {
      URI endpoint = RECEIVER.newEndpoint(503);

      criar(key(), "pag-1", APROVADO, endpoint);

      await().until(() -> RECEIVER.receivedBy(endpoint).size() == 2);
      await().during(QUIET).until(() -> RECEIVER.receivedBy(endpoint).size() == 2);
      List<WebhookReceiver.Received> received = RECEIVER.receivedBy(endpoint);
      assertThat(received).extracting(WebhookReceiver.Received::attempt).containsExactly("1", "2");
      assertThat(received).extracting(WebhookReceiver.Received::webhookId).doesNotContainNull();
      assertThat(received.get(1).webhookId()).isEqualTo(received.get(0).webhookId());
      assertThat(received.get(1).body()).isEqualTo(received.get(0).body());
    }

    @Test
    void retriesStopAtTheMaximum() {
      URI endpoint = RECEIVER.newEndpoint(500, 500, 500, 500);
      String transacaoId = transacaoId(criar(key(), "pag-1", APROVADO, endpoint));

      await().until(() -> RECEIVER.receivedBy(endpoint).size() == 3);
      await().during(QUIET).until(() -> RECEIVER.receivedBy(endpoint).size() == 3);

      JsonNode webhook = consulta(transacaoId).path("webhook");
      assertThat(webhook.path("tentativas").asInt()).isEqualTo(3);
      assertThat(webhook.path("entregue").asBoolean()).isFalse();
      assertThat(webhook.path("ultimoStatusHttp").asInt()).isEqualTo(500);
    }

    @Test
    void manualResendRepeatsTheSameWebhook() {
      URI endpoint = RECEIVER.newEndpoint();
      String transacaoId = transacaoId(criar(key(), "pag-1", APROVADO, endpoint));
      await().until(() -> consulta(transacaoId).path("webhook").path("entregue").asBoolean());

      HttpResponse<String> response =
          client.post(COBRANCAS + "/" + transacaoId + "/webhook/reenvios");

      assertThat(response.statusCode()).isEqualTo(200);
      JsonNode entrega = client.json(response);
      assertThat(entrega.path("tentativa").asInt()).isEqualTo(2);
      assertThat(entrega.path("statusHttp").asInt()).isEqualTo(200);
      assertThat(entrega.path("entregue").asBoolean()).isTrue();
      List<WebhookReceiver.Received> received = RECEIVER.receivedBy(endpoint);
      assertThat(received).hasSize(2);
      assertThat(received.get(1).body()).isEqualTo(received.get(0).body());
      assertThat(received.get(1).webhookId())
          .isEqualTo(received.get(0).webhookId())
          .isEqualTo(entrega.path("webhookId").asString());
      assertThat(received.get(1).attempt()).isEqualTo("2");
      assertThat(received.get(1).signature()).isEqualTo(received.get(0).signature());
    }

    @Test
    void resendOfPendingChargeIsConflict() {
      client.put(CONFIGURACAO, "{\"atrasoWebhookMs\": 60000}");
      String transacaoId = transacaoId(criar(key(), "pag-1", APROVADO, RECEIVER.newEndpoint()));

      HttpResponse<String> response =
          client.post(COBRANCAS + "/" + transacaoId + "/webhook/reenvios");

      assertThat(response.statusCode()).isEqualTo(409);
      assertThat(client.json(response).path("codigo").asString()).isEqualTo("COBRANCA_PENDENTE");
    }

    @Test
    void resendOfUnknownChargeIsNotFound() {
      HttpResponse<String> response =
          client.post(COBRANCAS + "/" + UUID.randomUUID() + "/webhook/reenvios");

      assertThat(response.statusCode()).isEqualTo(404);
      assertThat(client.json(response).path("codigo").asString())
          .isEqualTo("COBRANCA_NAO_ENCONTRADA");
    }
  }

  @Nested
  class IdempotencyKeyHeader {

    @Test
    void missingHeaderIsRejected() {
      HttpResponse<String> response =
          client.criar(null, cobranca("pag-1", "150.00", APROVADO, RECEIVER.newEndpoint()));

      assertThat(response.statusCode()).isEqualTo(400);
      assertThat(client.json(response).path("codigo").asString())
          .isEqualTo("IDEMPOTENCY_KEY_AUSENTE");
    }

    @Test
    void tooLongKeyIsRejected() {
      HttpResponse<String> response =
          criar("k".repeat(256), "pag-1", APROVADO, RECEIVER.newEndpoint());

      assertThat(response.statusCode()).isEqualTo(400);
      assertThat(client.json(response).path("codigo").asString())
          .isEqualTo("IDEMPOTENCY_KEY_INVALIDA");
    }

    @Test
    void repetitionWithSameBodyIsReplayed() {
      URI endpoint = RECEIVER.newEndpoint();
      String key = key();

      HttpResponse<String> primeira = criar(key, "pag-1", APROVADO, endpoint);
      HttpResponse<String> segunda = criar(key, "pag-1", APROVADO, endpoint);

      assertThat(primeira.statusCode()).isEqualTo(202);
      assertThat(segunda.statusCode()).isEqualTo(202);
      assertThat(transacaoId(segunda)).isEqualTo(transacaoId(primeira));
      assertThat(segunda.headers().firstValue("Idempotent-Replayed")).contains("true");
      await().until(() -> RECEIVER.receivedBy(endpoint).size() == 1);
      await().during(QUIET).until(() -> RECEIVER.receivedBy(endpoint).size() == 1);
    }

    @Test
    void sameKeyWithAnotherBodyIsRejected() {
      URI endpoint = RECEIVER.newEndpoint();
      String key = key();
      criar(key, "pag-1", APROVADO, endpoint);

      HttpResponse<String> response =
          client.criar(key, cobranca("pag-1", "151.00", APROVADO, endpoint));

      assertThat(response.statusCode()).isEqualTo(422);
      assertThat(client.json(response).path("codigo").asString())
          .isEqualTo("IDEMPOTENCY_KEY_REUSADA");
    }

    @Test
    void keyInProgressIsConflict() throws Exception {
      URI endpoint = RECEIVER.newEndpoint();
      String key = key();
      CompletableFuture<HttpResponse<String>> primeira =
          CompletableFuture.supplyAsync(() -> criar(key, "pag-1", ATRASO, endpoint));
      await().pollDelay(Duration.ofMillis(100)).until(() -> true);

      HttpResponse<String> segunda = criar(key, "pag-1", ATRASO, endpoint);

      assertThat(segunda.statusCode()).isEqualTo(409);
      assertThat(client.json(segunda).path("codigo").asString())
          .isEqualTo("IDEMPOTENCY_KEY_EM_PROCESSAMENTO");
      HttpResponse<String> concluida = primeira.get();
      assertThat(concluida.statusCode()).isEqualTo(202);
      HttpResponse<String> repeticao = criar(key, "pag-1", ATRASO, endpoint);
      assertThat(repeticao.statusCode()).isEqualTo(202);
      assertThat(transacaoId(repeticao)).isEqualTo(transacaoId(concluida));
    }

    @Test
    void keyIsFreeAfterSimulatedError() {
      URI endpoint = RECEIVER.newEndpoint();
      String key = key();
      client.put(CONFIGURACAO, "{\"modo\": \"ERRO\"}");
      assertThat(criar(key, "pag-1", APROVADO, endpoint).statusCode()).isEqualTo(500);

      client.put(CONFIGURACAO, "{\"modo\": \"CARTAO\"}");
      HttpResponse<String> response = criar(key, "pag-1", APROVADO, endpoint);

      assertThat(response.statusCode()).isEqualTo(202);
      assertThat(response.headers().firstValue("Idempotent-Replayed")).isEmpty();
    }
  }

  @Nested
  class ChargeLookup {

    @Test
    void pendingChargeLookup() {
      client.put(CONFIGURACAO, "{\"atrasoWebhookMs\": 60000}");
      String transacaoId = transacaoId(criar(key(), "pag-1", APROVADO, RECEIVER.newEndpoint()));

      HttpResponse<String> response = client.get(COBRANCAS + "/" + transacaoId);

      assertThat(response.statusCode()).isEqualTo(200);
      JsonNode body = client.json(response);
      assertThat(body.path("estado").asString()).isEqualTo("PENDENTE");
      assertThat(body.path("motivo").isNull()).isTrue();
      assertThat(body.path("cartaoFinal").asString()).isEqualTo("1111");
      assertThat(body.path("webhook").path("tentativas").asInt()).isZero();
      assertThat(body.path("webhook").path("entregue").asBoolean()).isFalse();
      assertThat(UUID.fromString(body.path("webhook").path("webhookId").asString())).isNotNull();
    }

    @Test
    void unknownChargeIsNotFound() {
      HttpResponse<String> response = client.get(COBRANCAS + "/" + UUID.randomUUID());

      assertThat(response.statusCode()).isEqualTo(404);
      assertThat(client.json(response).path("codigo").asString())
          .isEqualTo("COBRANCA_NAO_ENCONTRADA");
    }

    @Test
    void malformedIdentifierIsBadRequest() {
      assertThat(client.get(COBRANCAS + "/nao-e-uuid").statusCode()).isEqualTo(400);
    }
  }

  @Nested
  class Refund {

    @Test
    void approvedChargeIsRefunded() {
      URI endpoint = RECEIVER.newEndpoint();
      String transacaoId = transacaoId(criar(key(), "pag-1", APROVADO, endpoint));
      await().until(() -> "APROVADO".equals(consulta(transacaoId).path("estado").asString()));

      HttpResponse<String> response = estornar(transacaoId, key());

      assertThat(response.statusCode()).isEqualTo(200);
      JsonNode body = client.json(response);
      assertThat(body.path("transacaoId").asString()).isEqualTo(transacaoId);
      assertThat(body.path("estado").asString()).isEqualTo("ESTORNADO");
      assertThat(body.path("estornadaEm").asString()).isNotBlank();
      assertThat(response.headers().firstValue("Idempotent-Replayed")).isEmpty();
      JsonNode cobranca = consulta(transacaoId);
      assertThat(cobranca.path("estado").asString()).isEqualTo("ESTORNADO");
      assertThat(cobranca.path("estornadaEm").asString())
          .isEqualTo(body.path("estornadaEm").asString());
      await().during(QUIET).until(() -> RECEIVER.receivedBy(endpoint).size() == 1);
    }

    @Test
    void repeatedRefundIsReplayed() {
      String transacaoId = aprovada();
      String key = key();

      JsonNode first = client.json(estornar(transacaoId, key));
      HttpResponse<String> second = estornar(transacaoId, key);

      assertThat(second.statusCode()).isEqualTo(200);
      assertThat(second.headers().firstValue("Idempotent-Replayed")).contains("true");
      assertThat(client.json(second).path("estornadaEm").asString())
          .isEqualTo(first.path("estornadaEm").asString());
    }

    @Test
    void sameKeyForAnotherChargeIsRejected() {
      String key = key();
      assertThat(estornar(aprovada(), key).statusCode()).isEqualTo(200);

      HttpResponse<String> response = estornar(aprovada(), key);

      assertThat(response.statusCode()).isEqualTo(422);
      assertThat(client.json(response).path("codigo").asString())
          .isEqualTo("IDEMPOTENCY_KEY_REUSADA");
    }

    @Test
    void declinedChargeIsNotRefundable() {
      URI endpoint = RECEIVER.newEndpoint();
      String transacaoId = transacaoId(criar(key(), "pag-1", RECUSADO, endpoint));
      await().until(() -> "RECUSADO".equals(consulta(transacaoId).path("estado").asString()));
      String key = key();

      HttpResponse<String> response = estornar(transacaoId, key);

      assertThat(response.statusCode()).isEqualTo(409);
      assertThat(client.json(response).path("codigo").asString())
          .isEqualTo("COBRANCA_NAO_ESTORNAVEL");
      // The error is not kept under the key.
      assertThat(estornar(transacaoId, key).statusCode()).isEqualTo(409);
    }

    @Test
    void unknownChargeIsNotFound() {
      HttpResponse<String> response = estornar(UUID.randomUUID().toString(), key());

      assertThat(response.statusCode()).isEqualTo(404);
      assertThat(client.json(response).path("codigo").asString())
          .isEqualTo("COBRANCA_NAO_ENCONTRADA");
    }

    @Test
    void missingKeyIsRejected() {
      HttpResponse<String> response = estornar(aprovada(), null);

      assertThat(response.statusCode()).isEqualTo(400);
      assertThat(client.json(response).path("codigo").asString())
          .isEqualTo("IDEMPOTENCY_KEY_AUSENTE");
    }

    private String aprovada() {
      String transacaoId = transacaoId(criar(key(), "pag-1", APROVADO, RECEIVER.newEndpoint()));
      await().until(() -> "APROVADO".equals(consulta(transacaoId).path("estado").asString()));
      return transacaoId;
    }

    private HttpResponse<String> estornar(String transacaoId, String key) {
      return client.postWithKey(COBRANCAS + "/" + transacaoId + "/estornos", key);
    }
  }

  private HttpResponse<String> criar(String key, String referencia, String cartao, URI url) {
    return client.criar(key, cobranca(referencia, "150.00", cartao, url));
  }

  private JsonNode webhookOf(String cartao) {
    URI endpoint = RECEIVER.newEndpoint();
    assertThat(criar(key(), "pag-1", cartao, endpoint).statusCode()).isEqualTo(202);
    return firstWebhook(endpoint);
  }

  private JsonNode firstWebhook(URI endpoint) {
    await().until(() -> !RECEIVER.receivedBy(endpoint).isEmpty());
    return client.json(RECEIVER.receivedBy(endpoint).getFirst().body());
  }

  private JsonNode consulta(String transacaoId) {
    return client.json(client.get(COBRANCAS + "/" + transacaoId));
  }

  private String transacaoId(HttpResponse<String> response) {
    return client.json(response).path("transacaoId").asString();
  }

  private static void assertConfiguration(
      JsonNode body, String modo, long atrasoRespostaMs, long atrasoWebhookMs) {
    assertThat(body.path("modo").asString()).isEqualTo(modo);
    assertThat(body.path("atrasoRespostaMs").asLong()).isEqualTo(atrasoRespostaMs);
    assertThat(body.path("atrasoWebhookMs").asLong()).isEqualTo(atrasoWebhookMs);
  }

  private static String key() {
    return UUID.randomUUID().toString();
  }

  private static WebhookReceiver newReceiver() {
    try {
      return new WebhookReceiver();
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }
}
