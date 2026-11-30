package br.pucrs.eventflow.iam;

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
                new SpringApplicationBuilder(IamApplication.class)
                    .run("--DB_USER=user", "--DB_PASSWORD=password", "--PORT=0"))
        .satisfies(error -> assertThat(messageChain(error)).contains("DB_URL"));
  }

  @Test
  void refusesToStartWithoutKeycloakAddressesNamingThem() {
    assertThatThrownBy(
            () ->
                new SpringApplicationBuilder(IamApplication.class)
                    .run(
                        "--DB_URL=jdbc:postgresql://localhost:5432/iam_db",
                        "--DB_USER=user",
                        "--DB_PASSWORD=password",
                        "--PORT=0"))
        .satisfies(
            error ->
                assertThat(messageChain(error))
                    .contains("KEYCLOAK_ISSUER_URI")
                    .contains("KEYCLOAK_JWK_SET_URI"));
  }

  private static String messageChain(Throwable error) {
    StringBuilder messages = new StringBuilder();
    for (Throwable current = error; current != null; current = current.getCause()) {
      messages.append(current.getMessage()).append('\n');
    }
    return messages.toString();
  }
}
