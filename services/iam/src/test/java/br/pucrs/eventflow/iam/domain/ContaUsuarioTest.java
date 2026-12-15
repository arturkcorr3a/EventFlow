package br.pucrs.eventflow.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ContaUsuarioTest {

  private static final UUID ID = UUID.fromString("c0000000-0000-4000-8000-000000000003");

  @Test
  void nameJoinsFirstAndLastNameAndEnabledIsActive() {
    ContaUsuario conta =
        ContaUsuario.of(
            ID,
            "maria@example.com",
            " Maria ",
            "Silveira Prado",
            "maria@example.com",
            true,
            List.of(Papel.CLIENTE));

    assertThat(conta.nome()).isEqualTo("Maria Silveira Prado");
    assertThat(conta.email()).isEqualTo("maria@example.com");
    assertThat(conta.estado()).isEqualTo(EstadoUsuario.ATIVO);
  }

  @Test
  void withoutNamesTheUsernameIsTheNameAndDisabledIsBlocked() {
    ContaUsuario conta = ContaUsuario.of(ID, "operador01", null, " ", "", false, List.of());

    assertThat(conta.nome()).isEqualTo("operador01");
    assertThat(conta.email()).isNull();
    assertThat(conta.estado()).isEqualTo(EstadoUsuario.BLOQUEADO);
  }

  @Test
  void onlyFirstNameIsEnough() {
    assertThat(ContaUsuario.of(ID, "u", "Ana", null, null, true, List.of()).nome())
        .isEqualTo("Ana");
  }

  @Test
  void rolesComeInDeclarationOrderWithoutRepeats() {
    ContaUsuario conta =
        ContaUsuario.of(
            ID,
            "u",
            "A",
            "B",
            null,
            true,
            List.of(Papel.ADMIN, Papel.CLIENTE, Papel.ADMIN, Papel.OPERADOR));

    assertThat(conta.papeis()).containsExactly(Papel.CLIENTE, Papel.OPERADOR, Papel.ADMIN);
  }

  @Test
  void idStateAndRolesAreRequired() {
    assertThatThrownBy(() -> new ContaUsuario(null, "n", "e", EstadoUsuario.ATIVO, List.of()))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new ContaUsuario(ID, "n", "e", null, List.of()))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new ContaUsuario(ID, "n", "e", EstadoUsuario.ATIVO, null))
        .isInstanceOf(NullPointerException.class);
  }
}
