package br.pucrs.eventflow.checkout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

/**
 * Scenario "Variável obrigatória ausente" of the servico-base spec and scenario "Variável ausente"
 * of the outbox-checkout spec. Does not need Docker.
 */
class RequiredEnvironmentVariablesTest {

  @Test
  void refusesToStartWithoutDatabaseUrlNamingTheVariable() {
    assertThatThrownBy(
            () ->
                new SpringApplicationBuilder(CheckoutApplication.class)
                    .run("--DB_USER=user", "--DB_PASSWORD=password", "--PORT=0"))
        .satisfies(error -> assertThat(messageChain(error)).contains("DB_URL"));
  }

  @Test
  void refusesToStartWithoutKafkaNamingTheVariable() {
    assertThatThrownBy(
            () ->
                new SpringApplicationBuilder(CheckoutApplication.class)
                    .run(
                        "--DB_URL=jdbc:postgresql://localhost:1/checkout_db",
                        "--DB_USER=user",
                        "--DB_PASSWORD=password",
                        "--KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
                        "--KEYCLOAK_JWK_SET_URI=http://localhost:1/certs",
                        "--PORT=0"))
        .satisfies(
            error ->
                assertThat(messageChain(error))
                    .contains("Missing required environment variables: KAFKA_BOOTSTRAP_SERVERS"));
  }

  @Test
  void refusesToStartWithoutTheWebhookSecretNamingTheVariable() {
    assertThatThrownBy(
            () ->
                new SpringApplicationBuilder(CheckoutApplication.class)
                    .run(
                        "--DB_URL=jdbc:postgresql://localhost:1/checkout_db",
                        "--DB_USER=user",
                        "--DB_PASSWORD=password",
                        "--KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
                        "--KEYCLOAK_JWK_SET_URI=http://localhost:1/certs",
                        "--KAFKA_BOOTSTRAP_SERVERS=localhost:9094",
                        "--PORT=0"))
        .satisfies(
            error ->
                assertThat(messageChain(error))
                    .contains("Missing required environment variables: PAGAMENTO_WEBHOOK_SECRET"));
  }

  private static String messageChain(Throwable error) {
    StringBuilder messages = new StringBuilder();
    for (Throwable current = error; current != null; current = current.getCause()) {
      messages.append(current.getMessage()).append('\n');
    }
    return messages.toString();
  }
}
