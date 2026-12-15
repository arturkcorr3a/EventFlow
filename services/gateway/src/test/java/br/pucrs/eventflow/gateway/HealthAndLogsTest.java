package br.pucrs.eventflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Scenarios "Gateway em execução" and "Log do gateway em JSON" of the api-gateway spec. */
@ExtendWith(OutputCaptureExtension.class)
class HealthAndLogsTest {

  private final JsonMapper json = JsonMapper.builder().build();
  private ConfigurableApplicationContext gateway;

  @AfterEach
  void stop() {
    if (gateway != null) {
      gateway.close();
    }
  }

  @Test
  void healthIsUp() throws Exception {
    gateway = new SpringApplicationBuilder(GatewayApplication.class).run("--PORT=0");
    String port = gateway.getEnvironment().getProperty("local.server.port");

    HttpResponse<String> response =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"))
                    .build(),
                HttpResponse.BodyHandlers.ofString());

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(json.readTree(response.body()).path("status").asString()).isEqualTo("UP");
  }

  @Test
  void logsAreJsonWithGatewayName(CapturedOutput output) {
    gateway = new SpringApplicationBuilder(GatewayApplication.class).run("--PORT=0");

    List<JsonNode> lines =
        output.getOut().lines().filter(line -> !line.isBlank()).map(json::readTree).toList();

    assertThat(lines).isNotEmpty();
    assertThat(lines)
        .allSatisfy(
            line -> {
              assertThat(line.path("@timestamp").asString()).isNotBlank();
              assertThat(line.at("/log/level").asString()).isNotBlank();
              assertThat(line.has("message")).isTrue();
              assertThat(line.at("/service/name").asString()).isEqualTo("gateway");
            });
  }
}
