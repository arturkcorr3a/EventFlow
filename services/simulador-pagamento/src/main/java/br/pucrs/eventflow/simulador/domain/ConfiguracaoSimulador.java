package br.pucrs.eventflow.simulador.domain;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Behavior of the simulator: the mode and the delays of the synchronous answer and of the webhook.
 *
 * @param modo how the scenario is picked
 * @param atrasoResposta delay of the answer to a charge of the delay scenario
 * @param atrasoWebhook time between the answer to a charge and the first webhook delivery
 */
public record ConfiguracaoSimulador(
    ModoSimulacao modo, Duration atrasoResposta, Duration atrasoWebhook) {

  /** Upper bound of each delay, so that a wrong value cannot hold requests indefinitely. */
  public static final Duration ATRASO_MAXIMO = Duration.ofMillis(120_000);

  /** Validates the fields; throws {@link ConfiguracaoInvalidaException} naming the invalid ones. */
  public ConfiguracaoSimulador {
    List<String> invalidos = new ArrayList<>();
    if (modo == null) {
      invalidos.add("modo");
    }
    if (!dentroDoLimite(atrasoResposta)) {
      invalidos.add("atrasoRespostaMs");
    }
    if (!dentroDoLimite(atrasoWebhook)) {
      invalidos.add("atrasoWebhookMs");
    }
    if (!invalidos.isEmpty()) {
      throw new ConfiguracaoInvalidaException(invalidos);
    }
  }

  /**
   * Builds a configuration from the fields of a request; an omitted field takes the value of {@code
   * padrao} (the initial configuration from the environment).
   *
   * @param modo name of a {@link ModoSimulacao}, case-insensitive, or {@code null}
   * @param atrasoRespostaMs response delay in milliseconds, or {@code null}
   * @param atrasoWebhookMs webhook delay in milliseconds, or {@code null}
   * @param padrao values of the omitted fields
   */
  public static ConfiguracaoSimulador de(
      String modo, Long atrasoRespostaMs, Long atrasoWebhookMs, ConfiguracaoSimulador padrao) {
    List<String> invalidos = new ArrayList<>();
    ModoSimulacao modoEscolhido = padrao.modo();
    if (modo != null) {
      try {
        modoEscolhido = ModoSimulacao.valueOf(modo.trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException e) {
        invalidos.add("modo");
      }
    }
    Duration resposta =
        atrasoRespostaMs == null ? padrao.atrasoResposta() : Duration.ofMillis(atrasoRespostaMs);
    Duration webhook =
        atrasoWebhookMs == null ? padrao.atrasoWebhook() : Duration.ofMillis(atrasoWebhookMs);
    if (!dentroDoLimite(resposta)) {
      invalidos.add("atrasoRespostaMs");
    }
    if (!dentroDoLimite(webhook)) {
      invalidos.add("atrasoWebhookMs");
    }
    if (!invalidos.isEmpty()) {
      throw new ConfiguracaoInvalidaException(invalidos);
    }
    return new ConfiguracaoSimulador(modoEscolhido, resposta, webhook);
  }

  /** Scenario of a charge with this card number. */
  public Cenario cenarioPara(String numeroCartao) {
    return modo.cenarioPara(numeroCartao);
  }

  private static boolean dentroDoLimite(Duration atraso) {
    return atraso != null && !atraso.isNegative() && atraso.compareTo(ATRASO_MAXIMO) <= 0;
  }
}
