package br.pucrs.eventflow.inventario;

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
                new SpringApplicationBuilder(InventarioApplication.class)
                    .run("--DB_USER=user", "--DB_PASSWORD=password", "--PORT=0"))
        .satisfies(error -> assertThat(messageChain(error)).contains("DB_URL"));
  }

  private static String messageChain(Throwable error) {
    StringBuilder messages = new StringBuilder();
    for (Throwable current = error; current != null; current = current.getCause()) {
      messages.append(current.getMessage()).append('\n');
    }
    return messages.toString();
  }
}
