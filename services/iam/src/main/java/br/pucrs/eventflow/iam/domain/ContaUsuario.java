package br.pucrs.eventflow.iam.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * An account of the identity provider, as the Admin sees it in the user management (US-16): its id
 * (the {@code sub} of its tokens), name, e-mail, state and effective platform roles.
 *
 * <p>Unlike the {@link Usuario} profile, the account may lack a name or an e-mail (accounts created
 * in the console of the provider), so both may be null.
 */
public record ContaUsuario(
    UUID id, String nome, String email, EstadoUsuario estado, List<Papel> papeis) {

  /** Requires id, state and roles; keeps the roles in declaration order, without repeats. */
  public ContaUsuario {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(estado, "estado");
    Objects.requireNonNull(papeis, "papeis");
    papeis = Papel.fromTokenRoles(papeis.stream().map(Papel::name).toList());
  }

  /**
   * The account built from the fields of the provider: the name is first and last name joined, or
   * the username when both are missing; a disabled account is {@code BLOQUEADO}.
   */
  public static ContaUsuario of(
      UUID id,
      String username,
      String firstName,
      String lastName,
      String email,
      boolean enabled,
      List<Papel> papeis) {
    String nome = (blankToEmpty(firstName) + " " + blankToEmpty(lastName)).strip();
    return new ContaUsuario(
        id,
        nome.isEmpty() ? blankToNull(username) : nome,
        blankToNull(email),
        enabled ? EstadoUsuario.ATIVO : EstadoUsuario.BLOQUEADO,
        papeis);
  }

  private static String blankToEmpty(String value) {
    return value == null ? "" : value.strip();
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }
}
