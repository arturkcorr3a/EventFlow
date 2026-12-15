package br.pucrs.eventflow.telemetria;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** Scenario "Variável obrigatória ausente" of the servico-base spec. Does not need Docker. */
class RequiredEnvironmentVariablesTest {

  @Test
  void refusesToStartWithoutDatabaseUrlNamingTheVariable() {
    assertThatThrownBy(
            () ->
                new SpringApplicationBuilder(TelemetriaApplication.class)
                    .run("--DB_USER=user", "--DB_PASSWORD=password", "--PORT=0"))
        .satisfies(error -> assertThat(messageChain(error)).contains("DB_URL"));
  }

  @Test
  void refusesToStartWithoutKafkaBootstrapServersNamingTheVariable() {
    assertThatThrownBy(
            () ->
                new SpringApplicationBuilder(TelemetriaApplication.class)
                    .run(
                        "--DB_URL=jdbc:postgresql://localhost:5432/telemetria_db",
                        "--DB_USER=user",
                        "--DB_PASSWORD=password",
                        "--KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
                        "--KEYCLOAK_JWK_SET_URI=http://localhost:1/certs",
                        "--PORT=0"))
        .satisfies(error -> assertThat(messageChain(error)).contains("KAFKA_BOOTSTRAP_SERVERS"));
  }

  private static String messageChain(Throwable error) {
    StringBuilder messages = new StringBuilder();
    for (Throwable current = error; current != null; current = current.getCause()) {
      messages.append(current.getMessage()).append('\n');
    }
    return messages.toString();
  }
}
