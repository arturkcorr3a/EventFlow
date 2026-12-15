package br.pucrs.eventflow.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Scenario "Keycloak fora do ar" of the autorizacao-rbac spec. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class JwksUnavailableTest {

  private static final int CLOSED_PORT = freePort();
  private static final WireMockServer CHECKOUT = startCheckout();

  @DynamicPropertySource
  static void pointJwksToClosedPort(DynamicPropertyRegistry registry) {
    registry.add("CHECKOUT_URL", CHECKOUT::baseUrl);
    registry.add("KEYCLOAK_JWK_SET_URI", () -> "http://localhost:" + CLOSED_PORT + "/certs");
  }

  @AfterAll
  static void stopCheckout() {
    CHECKOUT.stop();
  }

  @Value("${local.server.port}")
  private int port;

  @Test
  void unreachableKeysGive503WithoutReachingTheService() throws Exception {
    HttpResponse<String> response =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/checkout/pedidos"))
                    .header("Authorization", "Bearer " + TestRealm.token("CLIENTE"))
                    .build(),
                HttpResponse.BodyHandlers.ofString());

    assertThat(response.statusCode()).isEqualTo(503);
    assertThat(response.body())
        .doesNotContain(String.valueOf(CLOSED_PORT))
        .doesNotContain("Exception");
    assertThat(CHECKOUT.getAllServeEvents()).isEmpty();
  }

  private static WireMockServer startCheckout() {
    WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
    server.start();
    server.stubFor(any(anyUrl()).willReturn(aResponse()));
    return server;
  }

  private static int freePort() {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    } catch (IOException error) {
      throw new IllegalStateException(error);
    }
  }
}
