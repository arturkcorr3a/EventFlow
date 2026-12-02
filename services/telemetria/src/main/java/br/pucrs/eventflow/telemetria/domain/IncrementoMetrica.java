package br.pucrs.eventflow.telemetria.domain;

import java.math.BigDecimal;

/** Non-negative counter deltas applied atomically to a 1-minute metric window. */
public record IncrementoMetrica(
    int visitas,
    int ingressosVendidos,
    BigDecimal receita,
    int reservasCriadas,
    int reservasExpiradas,
    int reservasCanceladas,
    int pedidosPagos) {

  /** Validates that all deltas are non-negative. */
  public IncrementoMetrica {
    if (visitas < 0
        || ingressosVendidos < 0
        || reservasCriadas < 0
        || reservasExpiradas < 0
        || reservasCanceladas < 0
        || pedidosPagos < 0) {
      throw new TelemetriaInvalidaException("Metric increments must be non-negative");
    }
    if (receita == null || receita.signum() < 0) {
      throw new TelemetriaInvalidaException("receita increment must be non-negative");
    }
  }

  /** Delta for a single {@code VISUALIZACAO_EVENTO} visit. */
  public static IncrementoMetrica visita() {
    return new IncrementoMetrica(1, 0, BigDecimal.ZERO, 0, 0, 0, 0);
  }

  /** Delta for a {@code reservation.created} event. */
  public static IncrementoMetrica reservaCriada() {
    return new IncrementoMetrica(0, 0, BigDecimal.ZERO, 1, 0, 0, 0);
  }

  /** Delta for a {@code reservation.expired} event. */
  public static IncrementoMetrica reservaExpirada() {
    return new IncrementoMetrica(0, 0, BigDecimal.ZERO, 0, 1, 0, 0);
  }

  /** Delta for a {@code reservation.cancelled} event. */
  public static IncrementoMetrica reservaCancelada() {
    return new IncrementoMetrica(0, 0, BigDecimal.ZERO, 0, 0, 1, 0);
  }

  /** Delta for an {@code order.paid} event. */
  public static IncrementoMetrica pedidoPago(BigDecimal valorTotal) {
    return new IncrementoMetrica(0, 0, valorTotal, 0, 0, 0, 1);
  }

  /** Delta for a {@code ticket.issued} event. */
  public static IncrementoMetrica ingressosEmitidos(int quantidade) {
    return new IncrementoMetrica(0, quantidade, BigDecimal.ZERO, 0, 0, 0, 0);
  }
}
