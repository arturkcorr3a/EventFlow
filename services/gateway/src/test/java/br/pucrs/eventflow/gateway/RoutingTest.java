package br.pucrs.eventflow.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** HTTP routing, unknown route and CORS scenarios of the api-gateway spec. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class RoutingTest {

  private static final String ALLOWED_ORIGIN = "http://spa.test";

  /** One fake server per service, in the order of the gateway routes. */
  private static final Map<String, WireMockServer> SERVICES = new LinkedHashMap<>();

  static {
    for (String service : new String[] {"iam", "inventario", "checkout", "emissao", "telemetria"}) {
      WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
      server.start();
      SERVICES.put(service, server);
    }
  }

  @DynamicPropertySource
  static void pointToFakeServices(DynamicPropertyRegistry registry) {
    SERVICES.forEach(
        (service, server) -> registry.add(service.toUpperCase() + "_URL", server::baseUrl));
    registry.add("CORS_ALLOWED_ORIGINS", () -> ALLOWED_ORIGIN);
    TestRealm.register(registry);
  }

  @AfterAll
  static void stopFakeServices() {
    SERVICES.values().forEach(WireMockServer::stop);
  }

  @Value("${local.server.port}")
  private int port;

  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void resetFakeServices() {
    SERVICES.values().forEach(WireMockServer::resetAll);
  }

  @Test
  void requestReachesOwningServiceWithPathAndQueryPreserved() throws Exception {
    SERVICES
        .get("inventario")
        .stubFor(
            get(urlEqualTo("/api/inventario/eventos?pagina=1"))
                .willReturn(aResponse().withStatus(200).withBody("[\"evento\"]")));

    HttpResponse<String> response = send(request("/api/inventario/eventos?pagina=1"));

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).isEqualTo("[\"evento\"]");
  }

  @Test
  void eachPrefixReachesOnlyItsService() throws Exception {
    SERVICES.forEach(
        (service, server) ->
            server.stubFor(any(anyUrl()).willReturn(aResponse().withBody(service))));

    for (String service : SERVICES.keySet()) {
      HttpResponse<String> response = send(request("/api/" + service + "/resource"));

      assertThat(response.body()).as("response of route /api/%s", service).isEqualTo(service);
    }
    SERVICES.forEach(
        (service, server) ->
            assertThat(server.getAllServeEvents()).as("calls to %s", service).hasSize(1));
  }

  @Test
  void authorizationIdempotencyHeadersAndBodyArePreserved() throws Exception {
    WireMockServer checkout = SERVICES.get("checkout");
    checkout.stubFor(post(urlEqualTo("/api/checkout/pedidos")).willReturn(aResponse()));
    String body = "{\"reservaId\":\"r-1\"}";
    // The gateway validates the token (US-14), so it must be a real one.
    String token = TestRealm.token("CLIENTE");

    send(
        request("/api/checkout/pedidos")
            .header("Authorization", "Bearer " + token)
            .header("Idempotency-Key", "key-123")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)));

    checkout.verify(
        postRequestedFor(urlEqualTo("/api/checkout/pedidos"))
            .withHeader("Authorization", equalTo("Bearer " + token))
            .withHeader("Idempotency-Key", equalTo("key-123"))
            .withRequestBody(equalToJson(body)));
  }

  @Test
  void serviceErrorIsPassedToClient() throws Exception {
    SERVICES
        .get("inventario")
        .stubFor(
            post(urlEqualTo("/api/inventario/reservas"))
                .willReturn(
                    aResponse()
                        .withStatus(409)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"mensagem\":\"Assento indisponível\"}")));

    HttpResponse<String> response =
        send(request("/api/inventario/reservas").POST(HttpRequest.BodyPublishers.ofString("{}")));

    assertThat(response.statusCode()).isEqualTo(409);
    assertThat(response.body()).isEqualTo("{\"mensagem\":\"Assento indisponível\"}");
  }

  @Test
  void unknownPathReturns404WithoutCallingServices() throws Exception {
    HttpResponse<String> response = send(request("/api/unknown/resource"));

    assertThat(response.statusCode()).isEqualTo(404);
    SERVICES.values().forEach(server -> assertThat(server.getAllServeEvents()).isEmpty());
  }

  /** The payment webhook of the Checkout stays on the internal network (US-30, design D4). */
  @Test
  void internalPaymentWebhookIsNotRouted() throws Exception {
    HttpResponse<String> response =
        send(
            request("/internal/webhooks/pagamentos")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}")));

    assertThat(response.statusCode()).isEqualTo(404);
    SERVICES.values().forEach(server -> assertThat(server.getAllServeEvents()).isEmpty());
  }

  @Test
  void preflightFromAllowedOriginGetsCorsHeaders() throws Exception {
    HttpResponse<String> response = send(preflight(ALLOWED_ORIGIN));

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Access-Control-Allow-Origin"))
        .hasValue(ALLOWED_ORIGIN);
    assertThat(
            response.headers().firstValue("Access-Control-Allow-Headers").orElse("").toLowerCase())
        .contains("authorization", "idempotency-key", "content-type");
  }

  @Test
  void disallowedOriginGetsNoCorsHeader() throws Exception {
    HttpResponse<String> response = send(preflight("http://malicious-site.test"));

    assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
  }

  @Test
  void preflightFromAllowedOriginAllowsCredentials() throws Exception {
    HttpResponse<String> response =
        send(
            request("/api/iam/sessao/renovacao")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", ALLOWED_ORIGIN)
                .header("Access-Control-Request-Method", "POST"));

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Access-Control-Allow-Credentials")).hasValue("true");
    assertThat(response.headers().firstValue("Access-Control-Allow-Origin"))
        .hasValue(ALLOWED_ORIGIN);
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
  }

  private HttpRequest.Builder preflight(String origin) {
    return request("/api/checkout/pedidos")
        .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
        .header("Origin", origin)
        .header("Access-Control-Request-Method", "POST")
        .header("Access-Control-Request-Headers", "authorization, idempotency-key, content-type");
  }

  private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }
}
