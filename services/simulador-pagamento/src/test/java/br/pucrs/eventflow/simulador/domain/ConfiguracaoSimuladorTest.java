package br.pucrs.eventflow.simulador.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Scenarios "Configuração do comportamento" of the simulador spec, at the domain level. */
class ConfiguracaoSimuladorTest {

  private static final ConfiguracaoSimulador PADRAO =
      new ConfiguracaoSimulador(
          ModoSimulacao.CARTAO, Duration.ofMillis(10_000), Duration.ofMillis(1_000));

  @Test
  void omittedFieldsTakeTheDefaults() {
    ConfiguracaoSimulador config = ConfiguracaoSimulador.de("erro", null, null, PADRAO);

    assertThat(config.modo()).isEqualTo(ModoSimulacao.ERRO);
    assertThat(config.atrasoResposta()).isEqualTo(Duration.ofMillis(10_000));
    assertThat(config.atrasoWebhook()).isEqualTo(Duration.ofMillis(1_000));
  }

  @Test
  void allFieldsAreApplied() {
    ConfiguracaoSimulador config = ConfiguracaoSimulador.de("ATRASO", 400L, 0L, PADRAO);

    assertThat(config)
        .isEqualTo(
            new ConfiguracaoSimulador(ModoSimulacao.ATRASO, Duration.ofMillis(400), Duration.ZERO));
    assertThat(ConfiguracaoSimulador.de(null, null, null, PADRAO)).isEqualTo(PADRAO);
  }

  @Test
  void forcedModeDecidesTheScenario() {
    ConfiguracaoSimulador config = ConfiguracaoSimulador.de("RECUSADO", null, null, PADRAO);

    assertThat(config.cenarioPara(CartoesTeste.APROVADO)).isEqualTo(Cenario.RECUSADO_CARTAO);
    assertThat(PADRAO.cenarioPara(CartoesTeste.ATRASO)).isEqualTo(Cenario.ATRASO);
  }

  @Test
  void rejectsUnknownModeAndDelaysOutOfRange() {
    assertThatThrownBy(() -> ConfiguracaoSimulador.de("LENTO", -1L, 120_001L, PADRAO))
        .isInstanceOfSatisfying(
            ConfiguracaoInvalidaException.class,
            e ->
                assertThat(e.campos())
                    .containsExactly("modo", "atrasoRespostaMs", "atrasoWebhookMs"));
  }

  @Test
  void acceptsTheMaximumDelay() {
    assertThat(ConfiguracaoSimulador.de(null, 120_000L, 120_000L, PADRAO).atrasoResposta())
        .isEqualTo(ConfiguracaoSimulador.ATRASO_MAXIMO);
  }

  @Test
  void constructorRejectsMissingFields() {
    assertThatThrownBy(() -> new ConfiguracaoSimulador(null, null, Duration.ofDays(1)))
        .isInstanceOfSatisfying(
            ConfiguracaoInvalidaException.class,
            e ->
                assertThat(e.campos())
                    .containsExactly("modo", "atrasoRespostaMs", "atrasoWebhookMs"));
  }
}
