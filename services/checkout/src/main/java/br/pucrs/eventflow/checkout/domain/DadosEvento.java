package br.pucrs.eventflow.checkout.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Copy of the event read from the Inventário catalog when the order is created. */
public record DadosEvento(UUID id, String nome, Instant dataHora, String local) {

  /** Requires every field. */
  public DadosEvento {
    Objects.requireNonNull(id, "id");
    Textos.requireText(nome, "nome");
    Objects.requireNonNull(dataHora, "dataHora");
    Textos.requireText(local, "local");
  }
}
