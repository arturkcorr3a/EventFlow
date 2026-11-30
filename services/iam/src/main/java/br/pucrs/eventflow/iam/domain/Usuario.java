package br.pucrs.eventflow.iam.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Local profile of a person with an account in the identity provider, linked to it by {@code
 * keycloakId} (the {@code sub} of the JWT). Name and e-mail are copies of the provider data.
 */
public record Usuario(
    UUID id, UUID keycloakId, String nome, String email, EstadoUsuario estado, Instant criadoEm) {

  /** Requires every field, with name and e-mail not blank, and strips them. */
  public Usuario {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(keycloakId, "keycloakId");
    Objects.requireNonNull(estado, "estado");
    Objects.requireNonNull(criadoEm, "criadoEm");
    nome = requireText(nome, "nome");
    email = requireText(email, "email");
  }

  /** Profile of a user seen for the first time: active, created now. */
  public static Usuario create(UUID keycloakId, String nome, String email, Instant now) {
    return new Usuario(UUID.randomUUID(), keycloakId, nome, email, EstadoUsuario.ATIVO, now);
  }

  /** The same profile with the name and e-mail currently held by the identity provider. */
  public Usuario updateFromProvider(String nome, String email) {
    return new Usuario(id, keycloakId, nome, email, estado, criadoEm);
  }

  private static String requireText(String value, String field) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(field + " must not be blank");
    }
    return value.strip();
  }
}
