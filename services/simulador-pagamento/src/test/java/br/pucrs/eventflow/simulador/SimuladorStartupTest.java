package br.pucrs.eventflow.simulador;

import static br.pucrs.eventflow.simulador.SimulatorClient.COBRANCAS;
import static br.pucrs.eventflow.simulador.SimulatorClient.CONFIGURACAO;
import static br.pucrs.eventflow.simulador.SimulatorClient.cobranca;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;

/**
 * Requirement "Estado em memória e operação sem dependências" and the initial configuration from
 * the environment: each test starts its own instance of the simulator.
 */
@ExtendWith(OutputCaptureExtension.class)
class SimuladorStartupTest {

  private static final String CARD = "4111111111111111";
  private static final String SECRET = "segredo-de-teste-com-mais-de-32-bytes";

  private final List<ConfigurableApplicationContext> contexts = new ArrayList<>();
  private final WebhookReceiver receiver;

  SimuladorStartupTest() throws Exception {
    receiver = new WebhookReceiver();
  }

  @AfterEach
  void stop() {
    contexts.forEach(ConfigurableApplicationContext::close);
    receiver.close();
  }

  @Test
  void startsWithOnlyTheWebhookSecret() {
    SimulatorClient client = start();

    HttpResponse<String> health = client.get("/actuator/health");

    assertThat(health.statusCode()).isEqualTo(200);
    assertThat(client.json(health).path("status").asString()).isEqualTo("UP");
    assertThat(client.get("/actuator/env").statusCode()).isEqualTo(404);
    assertThat(client.get("/actuator/beans").statusCode()).isEqualTo(404);
    assertThat(client.get("/actuator/configprops").statusCode()).isEqualTo(404);
    JsonNode config = client.json(client.get(CONFIGURACAO));
    assertThat(config.path("modo").asString()).isEqualTo("CARTAO");
    assertThat(config.path("atrasoRespostaMs").asLong()).isEqualTo(10_000);
    assertThat(config.path("atrasoWebhookMs").asLong()).isEqualTo(1_000);
  }

  @Test
  void refusesToStartWithoutTheWebhookSecret() {
    assertThatThrownBy(() -> startWithout())
        .satisfies(
            e ->
                assertThat(causes(e))
                    .anyMatch(message -> message.contains("PAGAMENTO_WEBHOOK_SECRET")));
  }

  @Test
  void refusesToStartWithTooShortWebhookSecret() {
    assertThatThrownBy(() -> startWithout("--PAGAMENTO_WEBHOOK_SECRET=curto"))
        .satisfies(
            e ->
                assertThat(causes(e))
                    .anyMatch(message -> message.contains("PAGAMENTO_WEBHOOK_SECRET"))
                    .noneMatch(message -> message.contains("curto")));
  }

  @Test
  void initialConfigurationComesFromTheEnvironment() {
    SimulatorClient client =
        start("--SIMULATOR_MODE=RECUSADO", "--SIMULATOR_RESPONSE_DELAY_MS=2500");

    JsonNode config = client.json(client.get(CONFIGURACAO));

    assertThat(config.path("modo").asString()).isEqualTo("RECUSADO");
    assertThat(config.path("atrasoRespostaMs").asLong()).isEqualTo(2500);
  }

  @Test
  void restartDiscardsTheState() {
    SimulatorClient first = start();
    String transacaoId =
        first
            .json(first.criar("k1", cobranca("pag-1", "10.00", CARD, receiver.newEndpoint())))
            .path("transacaoId")
            .asString();
    assertThat(first.get(COBRANCAS + "/" + transacaoId).statusCode()).isEqualTo(200);
    contexts.removeFirst().close();

    SimulatorClient second = start();

    assertThat(second.get(COBRANCAS + "/" + transacaoId).statusCode()).isEqualTo(404);
  }

  @Test
  void logsAreJsonWithoutTheCardNumber(CapturedOutput output) {
    SimulatorClient client = start("--SIMULATOR_WEBHOOK_DELAY_MS=0");
    URI endpoint = receiver.newEndpoint();

    client.criar("k1", cobranca("pag-1", "10.00", CARD, endpoint));
    client.criar("k2", cobranca("pag-2", "10.00", "4000000000000119", endpoint));
    await().until(() -> output.getOut().contains("Webhook"));

    List<String> lines = output.getOut().lines().filter(line -> !line.isBlank()).toList();
    assertThat(lines).isNotEmpty();
    assertThat(lines).noneMatch(line -> line.contains(CARD));
    assertThat(lines).noneMatch(line -> line.contains("4000000000000119"));
    assertThat(lines)
        .allSatisfy(
            line -> {
              JsonNode entry = client.json(line);
              assertThat(entry.path("@timestamp").asString()).isNotBlank();
              assertThat(entry.at("/log/level").asString()).isNotBlank();
              assertThat(entry.at("/service/name").asString()).isEqualTo("simulador-pagamento");
            });
  }

  private SimulatorClient start(String... args) {
    List<String> all = new ArrayList<>(List.of(args));
    all.add("--PAGAMENTO_WEBHOOK_SECRET=" + SECRET);
    return startWithout(all.toArray(String[]::new));
  }

  /** Starts with only the given arguments, without the webhook secret. */
  private SimulatorClient startWithout(String... args) {
    List<String> all = new ArrayList<>(List.of(args));
    all.add("--PORT=0");
    ConfigurableApplicationContext context =
        new SpringApplicationBuilder(SimuladorApplication.class).run(all.toArray(String[]::new));
    contexts.add(context);
    return new SimulatorClient(
        Integer.parseInt(context.getEnvironment().getProperty("local.server.port")));
  }

  /** Messages of an exception and of its causes. */
  private static List<String> causes(Throwable error) {
    List<String> messages = new ArrayList<>();
    for (Throwable e = error; e != null; e = e.getCause()) {
      messages.add(String.valueOf(e.getMessage()));
    }
    return messages;
  }
}
