package br.pucrs.eventflow.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Which events of the identity provider become audit records (design D4 of US-17). */
class AuditoriaCredencialTest {

  private static final Instant TIME = Instant.parse("2026-11-30T12:00:00.123Z");
  private static final UUID USER = UUID.fromString("cc0b9a62-dd53-48b6-b454-850e9845af27");
  private static final String AUTHOR = "3c74cf66-cccc-4139-99e1-3a5079622cb4";
  private static final String USER_PATH = "users/" + USER;

  // --- User events -----------------------------------------------------------------------

  @Test
  void loginBecomesLoginWithEmailAndClient() {
    AuditoriaCredencial registro =
        AuditoriaCredencial.from(
                userEvent("LOGIN", USER, null, Map.of("username", "ana@example.com")))
            .orElseThrow();

    assertThat(registro.tipo()).isEqualTo(TipoAuditoria.LOGIN);
    assertThat(registro.keycloakEventoId()).isEqualTo("event-1");
    assertThat(registro.keycloakId()).isEqualTo(USER);
    assertThat(registro.ip()).isEqualTo("172.17.0.1");
    assertThat(registro.ocorridoEm()).isEqualTo(TIME);
    assertThat(registro.detalhes())
        .containsExactly(
            Map.entry("email", "ana@example.com"), Map.entry("cliente", "eventflow-spa"));
  }

  @Test
  void loginErrorWithWrongPasswordBecomesFailureOfTheAccount() {
    AuditoriaCredencial registro =
        AuditoriaCredencial.from(
                userEvent(
                    "LOGIN_ERROR",
                    USER,
                    "invalid_user_credentials",
                    Map.of("username", "ana@example.com")))
            .orElseThrow();

    assertThat(registro.tipo()).isEqualTo(TipoAuditoria.FALHA_LOGIN);
    assertThat(registro.keycloakId()).isEqualTo(USER);
    assertThat(registro.detalhes())
        .containsEntry("email", "ana@example.com")
        .containsEntry("erro", "invalid_user_credentials");
  }

  @Test
  void loginErrorWithUnknownEmailHasNoAccountAndKeepsTheEmail() {
    AuditoriaCredencial registro =
        AuditoriaCredencial.from(
                userEvent(
                    "LOGIN_ERROR",
                    null,
                    "user_not_found",
                    Map.of("username", "ninguem@example.com")))
            .orElseThrow();

    assertThat(registro.tipo()).isEqualTo(TipoAuditoria.FALHA_LOGIN);
    assertThat(registro.keycloakId()).isNull();
    assertThat(registro.detalhes()).containsEntry("email", "ninguem@example.com");
  }

  @Test
  void logoutBecomesLogout() {
    AuditoriaCredencial registro =
        AuditoriaCredencial.from(userEvent("LOGOUT", USER, null, Map.of())).orElseThrow();

    assertThat(registro.tipo()).isEqualTo(TipoAuditoria.LOGOUT);
    assertThat(registro.keycloakId()).isEqualTo(USER);
    assertThat(registro.detalhes()).containsOnlyKeys("cliente");
  }

  @Test
  void passwordUpdateBecomesPasswordChangeByTheUser() {
    AuditoriaCredencial registro =
        AuditoriaCredencial.from(
                userEvent(
                    "UPDATE_CREDENTIAL",
                    USER,
                    null,
                    Map.of("credential_type", "password", "username", "ana@example.com")))
            .orElseThrow();

    assertThat(registro.tipo()).isEqualTo(TipoAuditoria.TROCA_SENHA);
    assertThat(registro.detalhes())
        .containsEntry("origem", AuditoriaCredencial.ORIGEM_USUARIO)
        .containsEntry("email", "ana@example.com");
  }

  @Test
  void otherCredentialUpdatesAreLeftOut() {
    assertThat(
            AuditoriaCredencial.from(
                userEvent("UPDATE_CREDENTIAL", USER, null, Map.of("credential_type", "otp"))))
        .isEmpty();
    assertThat(AuditoriaCredencial.from(userEvent("UPDATE_CREDENTIAL", USER, null, Map.of())))
        .isEmpty();
  }

  @Test
  void temporaryLockoutBecomesBruteForceBlock() {
    AuditoriaCredencial registro =
        AuditoriaCredencial.from(
                userEvent(
                    "USER_DISABLED_BY_TEMPORARY_LOCKOUT", USER, null, Map.of("num_failures", "2")))
            .orElseThrow();

    assertThat(registro.tipo()).isEqualTo(TipoAuditoria.BLOQUEIO);
    assertThat(registro.detalhes())
        .containsEntry("motivo", AuditoriaCredencial.MOTIVO_FORCA_BRUTA)
        .containsEntry("permanente", false)
        .containsEntry("falhas", 2);
  }

  @Test
  void permanentLockoutBecomesPermanentBlock() {
    AuditoriaCredencial registro =
        AuditoriaCredencial.from(
                userEvent(
                    "USER_DISABLED_BY_PERMANENT_LOCKOUT", USER, null, Map.of("num_failures", "x")))
            .orElseThrow();

    assertThat(registro.detalhes()).containsEntry("permanente", true).doesNotContainKey("falhas");
  }

  @Test
  void otherUserEventsAreLeftOut() {
    assertThat(AuditoriaCredencial.from(userEvent("CODE_TO_TOKEN", USER, null, Map.of())))
        .isEmpty();
    assertThat(AuditoriaCredencial.from(userEvent("UPDATE_PASSWORD", USER, null, Map.of())))
        .isEmpty();
  }

  @Test
  void userEventWithoutClientOrIpKeepsThemOut() {
    UserEvent event = new UserEvent("event-1", TIME, "LOGOUT", USER, null, null, null, null);

    AuditoriaCredencial registro = AuditoriaCredencial.from(event).orElseThrow();

    assertThat(registro.ip()).isNull();
    assertThat(registro.detalhes()).isEmpty();
  }

  // --- Admin events ----------------------------------------------------------------------

  @Test
  void realmRoleMappingCreatedBecomesRoleAssignment() {
    AuditoriaCredencial registro =
        AuditoriaCredencial.from(
                adminEvent(
                    "CREATE",
                    "REALM_ROLE_MAPPING",
                    USER_PATH + "/role-mappings/realm",
                    List.of("ORGANIZADOR"),
                    null,
                    Map.of()))
            .orElseThrow();

    assertThat(registro.tipo()).isEqualTo(TipoAuditoria.ALTERACAO_PAPEL);
    assertThat(registro.keycloakId()).isEqualTo(USER);
    assertThat(registro.keycloakEventoId()).isEqualTo("admin-1");
    assertThat(registro.ip()).isEqualTo("10.0.0.5");
    assertThat(registro.detalhes())
        .containsEntry("operacao", "ATRIBUICAO")
        .containsEntry("papeis", List.of("ORGANIZADOR"))
        .containsEntry("autor", AUTHOR);
  }

  @Test
  void clientRoleMappingDeletedBecomesRoleRemoval() {
    AuditoriaCredencial registro =
        AuditoriaCredencial.from(
                adminEvent(
                    "DELETE",
                    "CLIENT_ROLE_MAPPING",
                    USER_PATH + "/role-mappings/clients/abc",
                    List.of("manage-users"),
                    null,
                    Map.of()))
            .orElseThrow();

    assertThat(registro.tipo()).isEqualTo(TipoAuditoria.ALTERACAO_PAPEL);
    assertThat(registro.detalhes()).containsEntry("operacao", "REMOCAO");
  }

  @Test
  void roleMappingUpdatesAreLeftOut() {
    assertThat(
            AuditoriaCredencial.from(
                adminEvent(
                    "UPDATE",
                    "REALM_ROLE_MAPPING",
                    USER_PATH + "/role-mappings/realm",
                    List.of(),
                    null,
                    Map.of())))
        .isEmpty();
  }

  @Test
  void disablingAnEnabledAccountBecomesAdminBlock() {
    AuditoriaCredencial registro =
        AuditoriaCredencial.from(
                adminEvent(
                    "UPDATE",
                    "USER",
                    USER_PATH,
                    null,
                    false,
                    Map.of("previous_enabled", "true", "updated_enabled", "false")))
            .orElseThrow();

    assertThat(registro.tipo()).isEqualTo(TipoAuditoria.BLOQUEIO);
    assertThat(registro.detalhes())
        .containsEntry("motivo", AuditoriaCredencial.MOTIVO_ADMIN)
        .containsEntry("autor", AUTHOR);
  }

  @Test
  void reenablingOrUpdatingAnAccountAlreadyDisabledIsLeftOut() {
    assertThat(
            AuditoriaCredencial.from(
                adminEvent(
                    "UPDATE",
                    "USER",
                    USER_PATH,
                    null,
                    true,
                    Map.of("previous_enabled", "false", "updated_enabled", "true"))))
        .isEmpty();
    assertThat(
            AuditoriaCredencial.from(
                adminEvent(
                    "UPDATE",
                    "USER",
                    USER_PATH,
                    null,
                    false,
                    Map.of("previous_enabled", "false", "updated_enabled", "false"))))
        .isEmpty();
  }

  @Test
  void withoutEnabledDetailsTheRepresentationDecides() {
    assertThat(AuditoriaCredencial.from(adminEvent("UPDATE", "USER", USER_PATH, null, false, null)))
        .map(AuditoriaCredencial::tipo)
        .contains(TipoAuditoria.BLOQUEIO);
    assertThat(AuditoriaCredencial.from(adminEvent("UPDATE", "USER", USER_PATH, null, null, null)))
        .isEmpty();
  }

  @Test
  void passwordResetBecomesPasswordChangeByAnAdmin() {
    AuditoriaCredencial registro =
        AuditoriaCredencial.from(
                adminEvent("ACTION", "USER", USER_PATH + "/reset-password", null, null, null))
            .orElseThrow();

    assertThat(registro.tipo()).isEqualTo(TipoAuditoria.TROCA_SENHA);
    assertThat(registro.detalhes())
        .containsEntry("origem", AuditoriaCredencial.ORIGEM_ADMIN)
        .containsEntry("autor", AUTHOR);
  }

  @Test
  void otherAdminEventsAreLeftOut() {
    assertThat(AuditoriaCredencial.from(adminEvent("CREATE", "USER", USER_PATH, null, true, null)))
        .isEmpty();
    assertThat(
            AuditoriaCredencial.from(
                adminEvent("ACTION", "USER", USER_PATH + "/logout", null, null, null)))
        .isEmpty();
    assertThat(
            AuditoriaCredencial.from(
                adminEvent("CREATE", "REALM_ROLE", "roles/ORGANIZADOR", null, null, null)))
        .isEmpty();
    assertThat(
            AuditoriaCredencial.from(
                adminEvent(
                    "CREATE", "GROUP_MEMBERSHIP", USER_PATH + "/groups/x", null, null, null)))
        .isEmpty();
    assertThat(AuditoriaCredencial.from(adminEvent("UPDATE", "USER", null, null, false, null)))
        .isEmpty();
  }

  // --- Record ----------------------------------------------------------------------------

  @Test
  void detailsCannotBeChangedAfterwards() {
    Map<String, Object> detalhes = new HashMap<>(Map.of("email", "ana@example.com"));
    AuditoriaCredencial registro =
        new AuditoriaCredencial("event-1", USER, TipoAuditoria.LOGIN, null, detalhes, TIME);

    detalhes.put("email", "outro@example.com");

    assertThat(registro.detalhes()).containsEntry("email", "ana@example.com");
    assertThatThrownBy(() -> registro.detalhes().put("x", "y"))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void requiresEventIdKindAndInstant() {
    assertThatThrownBy(
            () -> new AuditoriaCredencial(null, USER, TipoAuditoria.LOGIN, null, Map.of(), TIME))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new AuditoriaCredencial("e", USER, null, null, Map.of(), TIME))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () -> new AuditoriaCredencial("e", USER, TipoAuditoria.LOGIN, null, Map.of(), null))
        .isInstanceOf(NullPointerException.class);
  }

  private static UserEvent userEvent(
      String type, UUID userId, String error, Map<String, String> details) {
    return new UserEvent(
        "event-1", TIME, type, userId, "172.17.0.1", error, "eventflow-spa", details);
  }

  private static AdminEvent adminEvent(
      String operation,
      String resource,
      String path,
      List<String> roles,
      Boolean enabled,
      Map<String, String> details) {
    return new AdminEvent(
        "admin-1", TIME, operation, resource, path, roles, enabled, AUTHOR, "10.0.0.5", details);
  }
}
