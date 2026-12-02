package br.pucrs.eventflow.simulador;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Minimal HTTP client of the simulator API used by the tests. */
final class SimulatorClient {

  static final String COBRANCAS = "/api/simulador-pagamento/cobrancas";
  static final String CONFIGURACAO = "/api/simulador-pagamento/configuracao";

  private final HttpClient http = HttpClient.newHttpClient();
  private final JsonMapper json = JsonMapper.builder().build();
  private final String base;

  SimulatorClient(int port) {
    this.base = "http://localhost:" + port;
  }

  HttpResponse<String> criar(String idempotencyKey, String body) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(base + COBRANCAS))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (idempotencyKey != null) {
      request.header("Idempotency-Key", idempotencyKey);
    }
    return send(request.build());
  }

  /** Body of a charge request. */
  static String cobranca(String referencia, String valor, String cartao, URI urlRetorno) {
    String template =
        "{\"referencia\": \"%s\", \"valor\": %s, \"numeroCartao\": \"%s\","
            + " \"urlRetorno\": \"%s\"}";
    return template.formatted(referencia, valor, cartao, urlRetorno);
  }

  HttpResponse<String> get(String path) {
    return send(HttpRequest.newBuilder(URI.create(base + path)).GET().build());
  }

  HttpResponse<String> post(String path) {
    return send(
        HttpRequest.newBuilder(URI.create(base + path))
            .POST(HttpRequest.BodyPublishers.noBody())
            .build());
  }

  /** A POST without body and with the given {@code Idempotency-Key}; none when null. */
  HttpResponse<String> postWithKey(String path, String idempotencyKey) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(base + path)).POST(HttpRequest.BodyPublishers.noBody());
    if (idempotencyKey != null) {
      request.header("Idempotency-Key", idempotencyKey);
    }
    return send(request.build());
  }

  HttpResponse<String> put(String path, String body) {
    return send(
        HttpRequest.newBuilder(URI.create(base + path))
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(body))
            .build());
  }

  HttpResponse<String> delete(String path) {
    return send(HttpRequest.newBuilder(URI.create(base + path)).DELETE().build());
  }

  JsonNode json(HttpResponse<String> response) {
    return json.readTree(response.body());
  }

  JsonNode json(String body) {
    return json.readTree(body);
  }

  private HttpResponse<String> send(HttpRequest request) {
    try {
      return http.send(request, HttpResponse.BodyHandlers.ofString());
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}
