package br.pucrs.eventflow.simulador.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.simulador.domain.ConfiguracaoInvalidaException;
import br.pucrs.eventflow.simulador.domain.ConfiguracaoSimulador;
import br.pucrs.eventflow.simulador.domain.ModoSimulacao;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Runtime configuration: change, invalid change and restore. */
class ConfiguracaoServiceTest {

  private final ConfiguracaoSimulador inicial =
      new ConfiguracaoSimulador(
          ModoSimulacao.CARTAO, Duration.ofSeconds(10), Duration.ofSeconds(1));
  private final ConfiguracaoService service = new ConfiguracaoService(inicial);

  @Test
  void changesAndRestores() {
    ConfiguracaoSimulador alterada = service.alterar("ATRASO", 400L, null);

    assertThat(service.atual()).isEqualTo(alterada);
    assertThat(alterada.atrasoResposta()).isEqualTo(Duration.ofMillis(400));
    assertThat(alterada.atrasoWebhook()).isEqualTo(Duration.ofSeconds(1));
    assertThat(service.restaurar()).isEqualTo(inicial);
    assertThat(service.atual()).isEqualTo(inicial);
  }

  @Test
  void invalidChangeKeepsTheConfigurationInForce() {
    service.alterar("ERRO", null, null);

    assertThatThrownBy(() -> service.alterar("LENTO", null, null))
        .isInstanceOf(ConfiguracaoInvalidaException.class);
    assertThat(service.atual().modo()).isEqualTo(ModoSimulacao.ERRO);
  }
}
