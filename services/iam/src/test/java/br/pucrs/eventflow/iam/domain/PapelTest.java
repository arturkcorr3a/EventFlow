package br.pucrs.eventflow.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class PapelTest {

  @Test
  void technicalRolesOfTheProviderAreLeftOut() {
    List<String> realmRoles = List.of("offline_access", "default-roles-eventflow", "CLIENTE");

    assertThat(Papel.fromTokenRoles(realmRoles)).containsExactly(Papel.CLIENTE);
  }

  @Test
  void platformRolesComeInDeclarationOrder() {
    List<String> realmRoles = List.of("ADMIN", "uma_authorization", "CLIENTE", "OPERADOR");

    assertThat(Papel.fromTokenRoles(realmRoles))
        .containsExactly(Papel.CLIENTE, Papel.OPERADOR, Papel.ADMIN);
  }

  @Test
  void noRolesGiveAnEmptyList() {
    assertThat(Papel.fromTokenRoles(List.of())).isEmpty();
  }

  @Test
  void roleNamesAreCaseSensitive() {
    assertThat(Papel.fromTokenRoles(List.of("cliente"))).isEmpty();
  }
}
