package br.pucrs.eventflow.telemetria.domain;

import java.util.Objects;

/** Per-service operational indicators for the operational dashboard (US-44). */
public record SaudeServico(
    String codigo,
    String nome,
    Double vazaoReqPorSegundo,
    Double latenciaP95Ms,
    double taxaErrosPercentual,
    EstadoServico estado) {

  /** Validates mandatory service identifiers and state. */
  public SaudeServico {
    Objects.requireNonNull(codigo, "codigo");
    Objects.requireNonNull(nome, "nome");
    Objects.requireNonNull(estado, "estado");
  }
}
