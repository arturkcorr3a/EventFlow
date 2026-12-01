package br.pucrs.eventflow.iam.domain;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** Rules of the user management (design D3 of US-16). */
class GestaoContaTest {

  private static final UUID ADMIN = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID OUTRA = UUID.fromString("b0000000-0000-4000-8000-000000000002");

  @ParameterizedTest
  @CsvSource({"OPERADOR,true", "OPERADOR,false", "ADMIN,true", "ADMIN,false"})
  void operatorAndAdminAreGivenAndTakenFromOtherAccounts(Papel papel, boolean grant) {
    assertThatCode(() -> GestaoConta.checkRoleChange(ADMIN, OUTRA, papel, grant))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest
  @EnumSource(
      value = Papel.class,
      names = {"CLIENTE", "ORGANIZADOR"})
  void clientAndOrganizerAreNotManaged(Papel papel) {
    assertThatThrownBy(() -> GestaoConta.checkRoleChange(ADMIN, OUTRA, papel, true))
        .isInstanceOf(PapelNaoGerenciavelException.class)
        .hasMessageContaining(papel.name());
    assertThatThrownBy(() -> GestaoConta.checkRoleChange(ADMIN, OUTRA, papel, false))
        .isInstanceOf(PapelNaoGerenciavelException.class);
    // Not managed comes before the own account rule.
    assertThatThrownBy(() -> GestaoConta.checkRoleChange(ADMIN, ADMIN, papel, false))
        .isInstanceOf(PapelNaoGerenciavelException.class);
  }

  @Test
  void adminCannotTakeAdminFromThemselves() {
    assertThatThrownBy(() -> GestaoConta.checkRoleChange(ADMIN, ADMIN, Papel.ADMIN, false))
        .isInstanceOf(PropriaContaException.class);
  }

  @Test
  void adminMayChangeTheOtherRolesOfTheirOwnAccount() {
    assertThatCode(
            () -> {
              GestaoConta.checkRoleChange(ADMIN, ADMIN, Papel.ADMIN, true);
              GestaoConta.checkRoleChange(ADMIN, ADMIN, Papel.OPERADOR, true);
              GestaoConta.checkRoleChange(ADMIN, ADMIN, Papel.OPERADOR, false);
            })
        .doesNotThrowAnyException();
  }

  @Test
  void adminCannotBlockThemselves() {
    assertThatThrownBy(() -> GestaoConta.checkBlock(ADMIN, ADMIN))
        .isInstanceOf(PropriaContaException.class);
    assertThatCode(() -> GestaoConta.checkBlock(ADMIN, OUTRA)).doesNotThrowAnyException();
  }

  @Test
  void roleIsRequired() {
    assertThatThrownBy(() -> GestaoConta.checkRoleChange(ADMIN, OUTRA, null, true))
        .isInstanceOf(NullPointerException.class);
  }
}
