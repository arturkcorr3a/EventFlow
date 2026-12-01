package br.pucrs.eventflow.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Gateway scenarios of the autorizacao-rbac spec: JWT validation at the edge. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class JwtValidationTest {

  private static final String ALLOWED_ORIGIN = "http://spa.test";

  private static final Map<String, WireMockServer> SERVICES = new LinkedHashMap<>();

  static {
    for (String service : new String[] {"iam", "inventario", "checkout", "emissao", "telemetria"}) {
      WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
      server.start();
      SERVICES.put(service, server);
    }
  }

  @DynamicPropertySource
  static void pointToFakes(DynamicPropertyRegistry registry) {
    SERVICES.forEach(
        (service, server) -> registry.add(service.toUpperCase() + "_URL", server::baseUrl));
    registry.add("CORS_ALLOWED_ORIGINS", () -> ALLOWED_ORIGIN);
    TestRealm.register(registry);
  }

  @AfterAll
  static void stopFakes() {
    SERVICES.values().forEach(WireMockServer::stop);
  }

  @Value("${local.server.port}")
  private int port;

  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void resetFakes() {
    SERVICES.values().forEach(WireMockServer::resetAll);
    SERVICES.values().forEach(server -> server.stubFor(any(anyUrl()).willReturn(aResponse())));
  }

  @Test
  void validTokenIsForwardedWithTheSameHeader() throws Exception {
    String token = TestRealm.token("CLIENTE");

    HttpResponse<String> response = send(request("/api/checkout/pedidos", token));

    assertThat(response.statusCode()).isEqualTo(200);
    SERVICES
        .get("checkout")
        .verify(
            getRequestedFor(urlEqualTo("/api/checkout/pedidos"))
                .withHeader("Authorization", equalTo("Bearer " + token)));
  }

  @Test
  void rejectedTokensGet401AndReachNoService() throws Exception {
    Instant past = Instant.now().minus(Duration.ofMinutes(10));
    String expired =
        TestRealm.sign(
            TestRealm.claims("CLIENTE")
                .issueTime(Date.from(past))
                .expirationTime(Date.from(past.plus(Duration.ofMinutes(5))))
                .build());
    String otherKey = TestRealm.signWithAnotherKey(TestRealm.claims("CLIENTE").build());
    String otherIssuer =
        TestRealm.sign(
            TestRealm.claims("CLIENTE").issuer("http://localhost:8180/realms/outro").build());

    for (String token : List.of(expired, otherKey, otherIssuer, "not-a-jwt")) {
      for (String service : SERVICES.keySet()) {
        HttpResponse<String> response = send(request("/api/" + service + "/recurso", token));

        assertThat(response.statusCode()).as(service).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate"))
            .hasValueSatisfying(value -> assertThat(value).startsWith("Bearer"));
      }
    }
    SERVICES.values().forEach(server -> assertThat(server.getAllServeEvents()).isEmpty());
  }

  @Test
  void requestWithoutTokenIsForwardedAndTheServiceDecides() throws Exception {
    HttpResponse<String> response = send(request("/api/inventario/catalogo/eventos", null));

    assertThat(response.statusCode()).isEqualTo(200);
    SERVICES
        .get("inventario")
        .verify(getRequestedFor(urlEqualTo("/api/inventario/catalogo/eventos")));
  }

  @Test
  void sessionRoutesAreNotChecked() throws Exception {
    String expired =
        TestRealm.sign(
            TestRealm.claims("CLIENTE")
                .issueTime(Date.from(Instant.now().minus(Duration.ofMinutes(10))))
                .expirationTime(Date.from(Instant.now().minus(Duration.ofMinutes(5))))
                .build());

    HttpResponse<String> response =
        send(
            request("/api/iam/sessao/renovacao", expired)
                .POST(HttpRequest.BodyPublishers.noBody()));

    assertThat(response.statusCode()).isEqualTo(200);
    SERVICES.get("iam").verify(postRequestedFor(urlEqualTo("/api/iam/sessao/renovacao")));
  }

  @Test
  void unauthorizedFromTheSpaCarriesCorsHeaders() throws Exception {
    String expired =
        TestRealm.sign(
            TestRealm.claims("CLIENTE")
                .issueTime(Date.from(Instant.now().minus(Duration.ofMinutes(10))))
                .expirationTime(Date.from(Instant.now().minus(Duration.ofMinutes(5))))
                .build());

    HttpResponse<String> response =
        send(request("/api/iam/me", expired).header("Origin", ALLOWED_ORIGIN));

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(response.headers().firstValue("Access-Control-Allow-Origin"))
        .hasValue(ALLOWED_ORIGIN);
    assertThat(response.headers().firstValue("Access-Control-Allow-Credentials")).hasValue("true");
  }

  private HttpRequest.Builder request(String path, String token) {
    HttpRequest.Builder builder =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    if (token != null) {
      builder.header("Authorization", "Bearer " + token);
    }
    return builder;
  }

  private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }
}
