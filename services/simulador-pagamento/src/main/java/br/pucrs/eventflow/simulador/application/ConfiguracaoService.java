package br.pucrs.eventflow.simulador.application;

import br.pucrs.eventflow.simulador.domain.ConfiguracaoSimulador;
import java.util.concurrent.atomic.AtomicReference;

/** Runtime configuration of the simulator, starting from the values of the environment. */
public class ConfiguracaoService {

  private final ConfiguracaoSimulador inicial;
  private final AtomicReference<ConfiguracaoSimulador> atual;

  /** Starts with the initial configuration, restored by {@link #restaurar()}. */
  public ConfiguracaoService(ConfiguracaoSimulador inicial) {
    this.inicial = inicial;
    this.atual = new AtomicReference<>(inicial);
  }

  /** Configuration in force. */
  public ConfiguracaoSimulador atual() {
    return atual.get();
  }

  /**
   * Replaces the configuration; omitted fields take the initial values.
   *
   * @throws br.pucrs.eventflow.simulador.domain.ConfiguracaoInvalidaException without changing the
   *     configuration in force
   */
  public ConfiguracaoSimulador alterar(String modo, Long atrasoRespostaMs, Long atrasoWebhookMs) {
    ConfiguracaoSimulador nova =
        ConfiguracaoSimulador.de(modo, atrasoRespostaMs, atrasoWebhookMs, inicial);
    atual.set(nova);
    return nova;
  }

  /** Restores the initial configuration. */
  public ConfiguracaoSimulador restaurar() {
    atual.set(inicial);
    return inicial;
  }
}
