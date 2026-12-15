package br.pucrs.eventflow.iam.domain;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Roles of the platform. Keycloak owns them and puts them in the JWT; the IAM does not store them.
 */
public enum Papel {
  CLIENTE,
  ORGANIZADOR,
  OPERADOR,
  ADMIN;

  /**
   * Whether the Admin gives and takes this role in the user management (US-16): only OPERADOR and
   * ADMIN. ORGANIZADOR changes with the accreditation of the producer (US-15), and CLIENTE is the
   * default role of every account.
   */
  public boolean isManagedByAdmin() {
    return this == OPERADOR || this == ADMIN;
  }

  /**
   * The platform roles among the realm roles of a token, in declaration order. Technical roles of
   * the identity provider, such as {@code offline_access}, are left out.
   */
  public static List<Papel> fromTokenRoles(Collection<String> realmRoles) {
    return Arrays.stream(values()).filter(papel -> realmRoles.contains(papel.name())).toList();
  }
}
