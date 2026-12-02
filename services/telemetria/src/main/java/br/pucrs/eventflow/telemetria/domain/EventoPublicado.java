package br.pucrs.eventflow.telemetria.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Domain projection of {@code event.published} from {@code inventario.eventos}. */
public record EventoPublicado(
    UUID eventoId,
    UUID organizadorUsuarioId,
    String nome,
    Instant dataHora,
    String local,
    List<SetorPublicado> setores) {

  /** Validates event metadata and sectors list. */
  public EventoPublicado {
    if (eventoId == null) {
      throw new TelemetriaInvalidaException("eventoId is required");
    }
    if (organizadorUsuarioId == null) {
      throw new TelemetriaInvalidaException("organizadorUsuarioId is required");
    }
    if (nome == null || nome.isBlank()) {
      throw new TelemetriaInvalidaException("nome is required");
    }
    nome = nome.trim();
    if (dataHora == null) {
      throw new TelemetriaInvalidaException("dataHora is required");
    }
    if (local == null || local.isBlank()) {
      throw new TelemetriaInvalidaException("local is required");
    }
    local = local.trim();
    if (setores == null) {
      throw new TelemetriaInvalidaException("setores is required");
    }
    for (SetorPublicado setor : setores) {
      if (setor == null) {
        throw new TelemetriaInvalidaException("setores must not contain null items");
      }
    }
    setores = List.copyOf(setores);
  }
}
