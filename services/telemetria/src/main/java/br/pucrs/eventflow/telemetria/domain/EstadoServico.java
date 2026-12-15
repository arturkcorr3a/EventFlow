package br.pucrs.eventflow.telemetria.domain;

/** Operational health state of a microservice shown in the operational dashboard (US-44). */
public enum EstadoServico {
  SAUDAVEL,
  ATENCAO,
  CRITICO,
  INDISPONIVEL;

  /**
   * Classifies a service's health from its liveness, p95 latency and 5xx error rate.
   *
   * @param up whether the service scrape target is up
   * @param latenciaP95Ms p95 latency in milliseconds, or {@code null} when there is no HTTP traffic
   * @param taxaErrosPercentual percentage of 5xx responses (0 to 100)
   * @return the resulting health state
   */
  public static EstadoServico classificar(
      boolean up, Double latenciaP95Ms, double taxaErrosPercentual) {
    if (!up) {
      return INDISPONIVEL;
    }
    if (taxaErrosPercentual >= 5.0 || (latenciaP95Ms != null && latenciaP95Ms >= 1000.0)) {
      return CRITICO;
    }
    if (taxaErrosPercentual >= 1.0 || (latenciaP95Ms != null && latenciaP95Ms >= 250.0)) {
      return ATENCAO;
    }
    return SAUDAVEL;
  }
}
