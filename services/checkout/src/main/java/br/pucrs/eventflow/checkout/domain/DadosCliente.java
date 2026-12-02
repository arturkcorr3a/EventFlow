package br.pucrs.eventflow.checkout.domain;

import java.util.Objects;
import java.util.UUID;

/** Copy of the customer taken from the access token when the order is created. */
public record DadosCliente(UUID id, String nome, String email) {

  /** Requires every field. */
  public DadosCliente {
    Objects.requireNonNull(id, "id");
    Textos.requireText(nome, "nome");
    Textos.requireText(email, "email");
  }
}
