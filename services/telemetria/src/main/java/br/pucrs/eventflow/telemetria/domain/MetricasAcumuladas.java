package br.pucrs.eventflow.telemetria.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

/** Accumulated totals for an event, derived by summing its 1-minute metric windows. */
public record MetricasAcumuladas(
    UUID eventoId,
    int visitas,
    int ingressosVendidos,
    BigDecimal receita,
    int reservasCriadas,
    int reservasExpiradas,
    int reservasCanceladas,
    int pedidosPagos,
    BigDecimal taxaConversao,
    List<OcupacaoSetor> ocupacaoSetores) {

  /** Validates event identity and copies the sector occupancy list defensively. */
  public MetricasAcumuladas {
    if (eventoId == null) {
      throw new TelemetriaInvalidaException("eventoId is required");
    }
    if (receita == null) {
      receita = BigDecimal.ZERO;
    }
    if (taxaConversao == null) {
      taxaConversao = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    }
    ocupacaoSetores = ocupacaoSetores == null ? List.of() : List.copyOf(ocupacaoSetores);
  }

  /** Sums all 1-minute windows and computes visit-to-purchase conversion. */
  public static MetricasAcumuladas de(
      UUID eventoId, List<MetricaJanela> janelas, List<OcupacaoSetor> ocupacaoSetores) {
    int visitas = 0;
    int ingressos = 0;
    BigDecimal receita = BigDecimal.ZERO;
    int criadas = 0;
    int expiradas = 0;
    int canceladas = 0;
    int pagos = 0;
    for (MetricaJanela j : janelas) {
      visitas += j.visitas();
      ingressos += j.ingressosVendidos();
      receita = receita.add(j.receita());
      criadas += j.reservasCriadas();
      expiradas += j.reservasExpiradas();
      canceladas += j.reservasCanceladas();
      pagos += j.pedidosPagos();
    }
    BigDecimal conversao =
        visitas <= 0
            ? BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP)
            : BigDecimal.valueOf(pagos)
                .divide(BigDecimal.valueOf(visitas), 4, RoundingMode.HALF_UP);
    return new MetricasAcumuladas(
        eventoId,
        visitas,
        ingressos,
        receita,
        criadas,
        expiradas,
        canceladas,
        pagos,
        conversao,
        ocupacaoSetores);
  }
}
