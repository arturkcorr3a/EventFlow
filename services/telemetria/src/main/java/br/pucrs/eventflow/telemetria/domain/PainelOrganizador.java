package br.pucrs.eventflow.telemetria.domain;

import java.util.List;
import java.util.UUID;

/** Full dashboard payload for one event owned by an Organizador (US-43.1). */
public record PainelOrganizador(
    UUID eventoId, String eventoNome, MetricasAcumuladas acumulado, List<MetricaJanela> janelas) {

  /** Validates required fields and copies the window series defensively. */
  public PainelOrganizador {
    if (eventoId == null) {
      throw new TelemetriaInvalidaException("eventoId is required");
    }
    if (eventoNome == null || eventoNome.isBlank()) {
      throw new TelemetriaInvalidaException("eventoNome is required");
    }
    if (acumulado == null) {
      throw new TelemetriaInvalidaException("acumulado is required");
    }
    janelas = janelas == null ? List.of() : List.copyOf(janelas);
  }
}
