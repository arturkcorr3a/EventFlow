package br.pucrs.eventflow.iam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.iam.domain.ContaUsuario;
import br.pucrs.eventflow.iam.domain.EstadoUsuario;
import br.pucrs.eventflow.iam.domain.Papel;
import br.pucrs.eventflow.iam.domain.PapelNaoGerenciavelException;
import br.pucrs.eventflow.iam.domain.PropriaContaException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DataAccessResourceFailureException;

/** Use cases of the gestao-usuarios spec, with doubles of the ports (design D4 and D5 of US-16). */
class AdminUsuarioServiceTest {

  private static final UUID ADMIN = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID CONTA = UUID.fromString("b0000000-0000-4000-8000-000000000002");

  private final UserDirectory directory = mock(UserDirectory.class);
  private final RoleAdmin roleAdmin = mock(RoleAdmin.class);
  private final UsuarioRepository usuarios = mock(UsuarioRepository.class);
  private final AdminUsuarioService service =
      new AdminUsuarioService(directory, roleAdmin, usuarios);

  @BeforeEach
  void accountExists() {
    when(directory.find(CONTA))
        .thenReturn(
            Optional.of(
                new ContaUsuario(
                    CONTA, "Ana", "ana@example.com", EstadoUsuario.ATIVO, List.of(Papel.CLIENTE))));
  }

  // --- Search --------------------------------------------------------------------------------

  @Test
  void searchAsksThePageOfTheProviderAndTheTotal() {
    List<ContaUsuario> page = List.of(directory.find(CONTA).orElseThrow());
    when(directory.count("maria")).thenReturn(3L);
    when(directory.search("maria", 2, 2)).thenReturn(page);

    Pagina<ContaUsuario> result = service.buscar("maria", 1, 2);

    assertThat(result.itens()).isEqualTo(page);
    assertThat(result.total()).isEqualTo(3);
    assertThat(result.page()).isEqualTo(1);
    assertThat(result.size()).isEqualTo(2);
    assertThat(result.totalPages()).isEqualTo(2);
  }

  @Test
  void searchWithoutMatchesDoesNotAskForTheList() {
    when(directory.count(null)).thenReturn(0L);

    assertThat(service.buscar(null, 0, 20).itens()).isEmpty();
    verify(directory, never()).search(any(), any(Integer.class), any(Integer.class));
  }

  @Test
  void pageFarPastTheEndDoesNotOverflow() {
    when(directory.count(null)).thenReturn(1L);

    service.buscar(null, Integer.MAX_VALUE, 100);

    verify(directory).search(null, Integer.MAX_VALUE, 100);
  }

  // --- Roles ---------------------------------------------------------------------------------

  @Test
  void grantAndRevokeChangeTheRoleOfAnExistingAccount() {
    service.atribuirPapel(ADMIN, CONTA, Papel.OPERADOR);
    service.removerPapel(ADMIN, CONTA, Papel.ADMIN);

    verify(roleAdmin).grant(CONTA, Papel.OPERADOR);
    verify(roleAdmin).revoke(CONTA, Papel.ADMIN);
    verifyNoInteractions(usuarios);
  }

  @Test
  void unmanagedRolesAreRefusedBeforeCallingTheProvider() {
    assertThatThrownBy(() -> service.atribuirPapel(ADMIN, CONTA, Papel.ORGANIZADOR))
        .isInstanceOf(PapelNaoGerenciavelException.class);
    assertThatThrownBy(() -> service.removerPapel(ADMIN, CONTA, Papel.CLIENTE))
        .isInstanceOf(PapelNaoGerenciavelException.class);

    verifyNoInteractions(directory, roleAdmin);
  }

  @Test
  void adminCannotTakeTheirOwnAdminRole() {
    assertThatThrownBy(() -> service.removerPapel(ADMIN, ADMIN, Papel.ADMIN))
        .isInstanceOf(PropriaContaException.class);

    verifyNoInteractions(directory, roleAdmin);
  }

  @Test
  void unknownAccountIsNotFoundAndNothingChanges() {
    UUID unknown = UUID.randomUUID();
    when(directory.find(unknown)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.atribuirPapel(ADMIN, unknown, Papel.OPERADOR))
        .isInstanceOf(UsuarioNaoEncontradoException.class);
    assertThatThrownBy(() -> service.bloquear(ADMIN, unknown))
        .isInstanceOf(UsuarioNaoEncontradoException.class);
    assertThatThrownBy(() -> service.desbloquear(ADMIN, unknown))
        .isInstanceOf(UsuarioNaoEncontradoException.class);

    verifyNoInteractions(roleAdmin, usuarios);
    verify(directory, never()).setEnabled(any(), anyBoolean());
  }

  @Test
  void unavailableProviderOnRoleChangeIsPropagated() {
    doThrow(new IdentityProviderUnavailableException("down", null))
        .when(roleAdmin)
        .grant(CONTA, Papel.OPERADOR);

    assertThatThrownBy(() -> service.atribuirPapel(ADMIN, CONTA, Papel.OPERADOR))
        .isInstanceOf(IdentityProviderUnavailableException.class);
  }

  // --- Blocking ------------------------------------------------------------------------------

  @Test
  void blockDisablesEndsTheSessionsAndThenStoresTheState() {
    service.bloquear(ADMIN, CONTA);

    InOrder order = inOrder(directory, usuarios);
    order.verify(directory).setEnabled(CONTA, false);
    order.verify(directory).logout(CONTA);
    order.verify(usuarios).updateEstado(CONTA, EstadoUsuario.BLOQUEADO);
  }

  @Test
  void unblockEnablesAndThenStoresTheState() {
    service.desbloquear(ADMIN, CONTA);

    InOrder order = inOrder(directory, usuarios);
    order.verify(directory).setEnabled(CONTA, true);
    order.verify(usuarios).updateEstado(CONTA, EstadoUsuario.ATIVO);
    verify(directory, never()).logout(any());
  }

  @Test
  void adminCannotBlockThemselves() {
    assertThatThrownBy(() -> service.bloquear(ADMIN, ADMIN))
        .isInstanceOf(PropriaContaException.class);

    verifyNoInteractions(directory, usuarios);
  }

  @Test
  void unavailableProviderStoresNothing() {
    doThrow(new IdentityProviderUnavailableException("down", null))
        .when(directory)
        .setEnabled(CONTA, false);

    assertThatThrownBy(() -> service.bloquear(ADMIN, CONTA))
        .isInstanceOf(IdentityProviderUnavailableException.class);

    verify(directory, never()).logout(any());
    verifyNoInteractions(usuarios);
  }

  @Test
  void failedLogoutStoresNothingAndLeavesTheAccountDisabled() {
    doThrow(new IdentityProviderUnavailableException("down", null)).when(directory).logout(CONTA);

    assertThatThrownBy(() -> service.bloquear(ADMIN, CONTA))
        .isInstanceOf(IdentityProviderUnavailableException.class);

    verifyNoInteractions(usuarios);
    verify(directory, never()).setEnabled(CONTA, true);
  }

  @Test
  void failedStoreAfterBlockingEnablesTheAccountAgain() {
    DataAccessResourceFailureException failure = new DataAccessResourceFailureException("db");
    when(usuarios.updateEstado(CONTA, EstadoUsuario.BLOQUEADO)).thenThrow(failure);

    assertThatThrownBy(() -> service.bloquear(ADMIN, CONTA)).isSameAs(failure);

    InOrder order = inOrder(directory);
    order.verify(directory).setEnabled(CONTA, false);
    order.verify(directory).setEnabled(CONTA, true);
  }

  @Test
  void failedStoreAfterUnblockingDisablesTheAccountAgain() {
    DataAccessResourceFailureException failure = new DataAccessResourceFailureException("db");
    when(usuarios.updateEstado(CONTA, EstadoUsuario.ATIVO)).thenThrow(failure);

    assertThatThrownBy(() -> service.desbloquear(ADMIN, CONTA)).isSameAs(failure);

    InOrder order = inOrder(directory);
    order.verify(directory).setEnabled(CONTA, true);
    order.verify(directory).setEnabled(CONTA, false);
  }

  @Test
  void failedCompensationIsLoggedAndTheOriginalErrorIsKept() {
    DataAccessResourceFailureException failure = new DataAccessResourceFailureException("db");
    when(usuarios.updateEstado(CONTA, EstadoUsuario.BLOQUEADO)).thenThrow(failure);
    doThrow(new IdentityProviderUnavailableException("down", null))
        .when(directory)
        .setEnabled(CONTA, true);

    assertThatThrownBy(() -> service.bloquear(ADMIN, CONTA)).isSameAs(failure);
  }
}
