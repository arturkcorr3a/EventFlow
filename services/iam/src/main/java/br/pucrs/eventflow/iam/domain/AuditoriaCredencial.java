package br.pucrs.eventflow.iam.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A record of the credential audit trail ({@code AUDITORIA_CREDENCIAL}), made from an event of the
 * identity provider. Records are only ever added, never changed (design D5 of US-17).
 *
 * <p>The factory methods decide which events become records (design D4 of US-17); every other event
 * of the provider is left out.
 *
 * @param keycloakEventoId id of the provider's event, so that importing it twice keeps one record
 * @param keycloakId account the event refers to; null for a login attempt with an unknown e-mail
 * @param tipo kind of credential event
 * @param ip address the request came from, as the provider saw it, or null
 * @param detalhes further facts, such as the e-mail typed, the roles changed or the author
 * @param ocorridoEm when it happened
 */
public record AuditoriaCredencial(
    String keycloakEventoId,
    UUID keycloakId,
    TipoAuditoria tipo,
    String ip,
    Map<String, Object> detalhes,
    Instant ocorridoEm) {

  /** Value of {@code detalhes.origem} for a password changed by the user. */
  public static final String ORIGEM_USUARIO = "USUARIO";

  /** Value of {@code detalhes.origem} for a password reset by an administrator. */
  public static final String ORIGEM_ADMIN = "ADMIN";

  /** Value of {@code detalhes.motivo} for an account disabled by an administrator. */
  public static final String MOTIVO_ADMIN = "ADMIN";

  /** Value of {@code detalhes.motivo} for an account locked by the brute force protection. */
  public static final String MOTIVO_FORCA_BRUTA = "FORCA_BRUTA";

  private static final Pattern USER_PATH =
      Pattern.compile(
          "^users/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})"
              + "(/.*)?$");

  /** Requires the event id, the kind and the instant; the details are kept in insertion order. */
  public AuditoriaCredencial {
    Objects.requireNonNull(keycloakEventoId, "keycloakEventoId");
    Objects.requireNonNull(tipo, "tipo");
    Objects.requireNonNull(ocorridoEm, "ocorridoEm");
    detalhes = Collections.unmodifiableMap(new LinkedHashMap<>(detalhes));
  }

  /** The record for a user event, or empty when the event is not a credential event. */
  public static Optional<AuditoriaCredencial> from(UserEvent event) {
    Map<String, Object> detalhes = new LinkedHashMap<>();
    String email = event.details().get("username");
    TipoAuditoria tipo;
    switch (event.type()) {
      case "LOGIN" -> {
        tipo = TipoAuditoria.LOGIN;
        put(detalhes, "email", email);
      }
      case "LOGIN_ERROR" -> {
        tipo = TipoAuditoria.FALHA_LOGIN;
        put(detalhes, "email", email);
        put(detalhes, "erro", event.error());
      }
      case "LOGOUT" -> tipo = TipoAuditoria.LOGOUT;
      case "UPDATE_CREDENTIAL" -> {
        if (!"password".equals(event.details().get("credential_type"))) {
          return Optional.empty();
        }
        tipo = TipoAuditoria.TROCA_SENHA;
        detalhes.put("origem", ORIGEM_USUARIO);
        put(detalhes, "email", email);
      }
      case "USER_DISABLED_BY_TEMPORARY_LOCKOUT", "USER_DISABLED_BY_PERMANENT_LOCKOUT" -> {
        tipo = TipoAuditoria.BLOQUEIO;
        detalhes.put("motivo", MOTIVO_FORCA_BRUTA);
        detalhes.put("permanente", event.type().endsWith("PERMANENT_LOCKOUT"));
        put(detalhes, "falhas", integer(event.details().get("num_failures")));
      }
      default -> {
        return Optional.empty();
      }
    }
    put(detalhes, "cliente", event.clientId());
    return Optional.of(
        new AuditoriaCredencial(
            event.id(), event.userId(), tipo, event.ipAddress(), detalhes, event.time()));
  }

  /** The record for an administrative change, or empty when it is not a credential event. */
  public static Optional<AuditoriaCredencial> from(AdminEvent event) {
    Matcher path = USER_PATH.matcher(event.resourcePath() == null ? "" : event.resourcePath());
    if (!path.matches()) {
      return Optional.empty();
    }
    UUID keycloakId = UUID.fromString(path.group(1));
    String subPath = path.group(2) == null ? "" : path.group(2);
    String operation = String.valueOf(event.operationType());
    String resource = String.valueOf(event.resourceType());

    Map<String, Object> detalhes = new LinkedHashMap<>();
    TipoAuditoria tipo;
    if (isRoleMapping(resource) && subPath.startsWith("/role-mappings")) {
      if (!operation.equals("CREATE") && !operation.equals("DELETE")) {
        return Optional.empty();
      }
      tipo = TipoAuditoria.ALTERACAO_PAPEL;
      detalhes.put("operacao", operation.equals("CREATE") ? "ATRIBUICAO" : "REMOCAO");
      detalhes.put("papeis", event.roleNames());
    } else if (resource.equals("USER") && subPath.isEmpty() && operation.equals("UPDATE")) {
      if (!disables(event)) {
        return Optional.empty();
      }
      tipo = TipoAuditoria.BLOQUEIO;
      detalhes.put("motivo", MOTIVO_ADMIN);
    } else if (resource.equals("USER")
        && subPath.equals("/reset-password")
        && operation.equals("ACTION")) {
      tipo = TipoAuditoria.TROCA_SENHA;
      detalhes.put("origem", ORIGEM_ADMIN);
    } else {
      return Optional.empty();
    }
    put(detalhes, "autor", event.authorId());
    return Optional.of(
        new AuditoriaCredencial(
            event.id(), keycloakId, tipo, event.ipAddress(), detalhes, event.time()));
  }

  private static boolean isRoleMapping(String resource) {
    return resource.equals("REALM_ROLE_MAPPING") || resource.equals("CLIENT_ROLE_MAPPING");
  }

  /**
   * Whether an update of a user disables an enabled account. The provider tells the flag before and
   * after the change; without those details, the representation sent is used instead.
   */
  private static boolean disables(AdminEvent event) {
    String updated = event.details().get("updated_enabled");
    if (updated != null) {
      return updated.equals("false") && !"false".equals(event.details().get("previous_enabled"));
    }
    return Boolean.FALSE.equals(event.representationEnabled());
  }

  private static Integer integer(String value) {
    try {
      return value == null ? null : Integer.valueOf(value);
    } catch (NumberFormatException e) {
      return null;
    }
  }

  private static void put(Map<String, Object> detalhes, String key, Object value) {
    if (value != null) {
      detalhes.put(key, value);
    }
  }
}
