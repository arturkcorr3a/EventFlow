package br.pucrs.eventflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Scenario "Serviço fora do ar" of the api-gateway spec. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class ServiceUnavailableTest {

  private static final int CLOSED_PORT = freePort();

  @DynamicPropertySource
  static void pointTelemetriaToClosedPort(DynamicPropertyRegistry registry) {
    registry.add("TELEMETRIA_URL", () -> "http://localhost:" + CLOSED_PORT);
  }

  @Value("${local.server.port}")
  private int port;

  @Test
  void serviceRefusingConnectionsReturns503WithoutInternalDetails() throws Exception {
    HttpResponse<String> response =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/telemetria/metricas"))
                    .build(),
                HttpResponse.BodyHandlers.ofString());

    assertThat(response.statusCode()).isEqualTo(503);
    assertThat(response.body())
        .doesNotContain(String.valueOf(CLOSED_PORT))
        .doesNotContain("Connection refused")
        .doesNotContain("Exception")
        .doesNotContain("\tat ");
  }

  private static int freePort() {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    } catch (IOException error) {
      throw new IllegalStateException(error);
    }
  }
}
