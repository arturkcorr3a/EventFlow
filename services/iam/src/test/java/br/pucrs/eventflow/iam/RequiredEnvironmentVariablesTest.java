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

  @Test
  void refusesToStartWithoutSessionSettingsNamingThem() {
    assertThatThrownBy(
            () ->
                new SpringApplicationBuilder(IamApplication.class)
                    .run(
                        "--DB_URL=jdbc:postgresql://localhost:5432/iam_db",
                        "--DB_USER=user",
                        "--DB_PASSWORD=password",
                        "--KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
                        "--KEYCLOAK_JWK_SET_URI=http://localhost:8180/certs",
                        "--PORT=0"))
        .satisfies(
            error ->
                assertThat(messageChain(error))
                    .contains("KEYCLOAK_URL")
                    .contains("KEYCLOAK_SPA_CLIENT_ID")
                    .contains("REDIS_HOST")
                    .contains("REDIS_PORT")
                    .contains("REDIS_PASSWORD"));
  }

  @Test
  void refusesToStartWithoutTheAdminApiClientNamingIt() {
    assertThatThrownBy(
            () ->
                new SpringApplicationBuilder(IamApplication.class)
                    .run(
                        "--DB_URL=jdbc:postgresql://localhost:5432/iam_db",
                        "--DB_USER=user",
                        "--DB_PASSWORD=password",
                        "--KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
                        "--KEYCLOAK_JWK_SET_URI=http://localhost:8180/certs",
                        "--KEYCLOAK_URL=http://localhost:8180",
                        "--KEYCLOAK_SPA_CLIENT_ID=eventflow-spa",
                        "--REDIS_HOST=localhost",
                        "--REDIS_PORT=6379",
                        "--REDIS_PASSWORD=password",
                        "--PORT=0"))
        .satisfies(
            error ->
                assertThat(messageChain(error))
                    .contains("KEYCLOAK_CLIENT_ID")
                    .contains("KEYCLOAK_CLIENT_SECRET"));
  }

  private static String messageChain(Throwable error) {
    StringBuilder messages = new StringBuilder();
    for (Throwable current = error; current != null; current = current.getCause()) {
      messages.append(current.getMessage()).append('\n');
    }
    return messages.toString();
  }
}
