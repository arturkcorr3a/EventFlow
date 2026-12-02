package br.pucrs.eventflow.telemetria.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Consolidated operational health snapshot of the EventFlow platform (US-44). */
public record PainelOperacional(
    Instant coletadoEm,
    int janelaMinutos,
    boolean fonteDisponivel,
    double vazaoReqPorSegundo,
    double latenciaP95Ms,
    double taxaErrosPercentual,
    long lagKafkaTotal,
    long outboxPendentes,
    long mensagensDlq,
    List<PontoSerieOperacional> serieVazao,
    List<PontoSerieOperacional> serieLatenciaP95Ms,
    List<SaudeServico> servicos,
    List<LagConsumidor> lags) {

  /** Validates mandatory fields and copies collections defensively. */
  public PainelOperacional {
    Objects.requireNonNull(coletadoEm, "coletadoEm");
    serieVazao = List.copyOf(Objects.requireNonNull(serieVazao, "serieVazao"));
    serieLatenciaP95Ms =
        List.copyOf(Objects.requireNonNull(serieLatenciaP95Ms, "serieLatenciaP95Ms"));
    servicos = List.copyOf(Objects.requireNonNull(servicos, "servicos"));
    lags = List.copyOf(Objects.requireNonNull(lags, "lags"));
  }

  /**
   * Builds a degraded snapshot when Prometheus cannot be reached, keeping the dashboard responsive.
   *
   * @param coletadoEm collection timestamp
   * @param janelaMinutos requested time window in minutes
   * @return snapshot with {@code fonteDisponivel = false} and zeroed indicators
   */
  public static PainelOperacional indisponivel(Instant coletadoEm, int janelaMinutos) {
    List<SaudeServico> servicosIndisponiveis =
        List.of(
            new SaudeServico("iam", "IAM", null, null, 0.0, EstadoServico.INDISPONIVEL),
            new SaudeServico(
                "inventario", "Inventário", null, null, 0.0, EstadoServico.INDISPONIVEL),
            new SaudeServico("checkout", "Checkout", null, null, 0.0, EstadoServico.INDISPONIVEL),
            new SaudeServico("emissao", "Emissão", null, null, 0.0, EstadoServico.INDISPONIVEL),
            new SaudeServico(
                "telemetria", "Telemetria", null, null, 0.0, EstadoServico.INDISPONIVEL));
    return new PainelOperacional(
        coletadoEm,
        janelaMinutos,
        false,
        0.0,
        0.0,
        0.0,
        0L,
        0L,
        0L,
        List.of(),
        List.of(),
        servicosIndisponiveis,
        List.of());
  }
}
