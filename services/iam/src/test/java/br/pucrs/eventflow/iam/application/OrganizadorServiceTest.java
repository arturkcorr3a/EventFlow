package br.pucrs.eventflow.iam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.iam.domain.CnpjInvalidoException;
import br.pucrs.eventflow.iam.domain.EstadoOrganizador;
import br.pucrs.eventflow.iam.domain.Organizador;
import br.pucrs.eventflow.iam.domain.Papel;
import br.pucrs.eventflow.iam.domain.SolicitacaoInvalidaException;
import br.pucrs.eventflow.iam.domain.TransicaoInvalidaException;
import br.pucrs.eventflow.iam.domain.Usuario;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataAccessResourceFailureException;

/** Use cases of the gestao-organizadores spec, with doubles of the ports (design D4 of US-15). */
class OrganizadorServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-01T09:00:00Z");
  private static final UUID KEYCLOAK_ID = UUID.randomUUID();

  private final OrganizadorRepository repository = mock(OrganizadorRepository.class);
  private final UsuarioService usuarioService = mock(UsuarioService.class);
  private final RoleAdmin roleAdmin = mock(RoleAdmin.class);
  private final OrganizadorService service =
      new OrganizadorService(
          repository, usuarioService, roleAdmin, Clock.fixed(NOW, ZoneOffset.UTC));

  private Usuario ana;

  @BeforeEach
  void profile() {
    ana = Usuario.create(KEYCLOAK_ID, "Ana Souza", "ana@example.com", NOW.minusSeconds(3600));
    when(usuarioService.syncProfile(KEYCLOAK_ID, "Ana Souza", "ana@example.com")).thenReturn(ana);
  }

  // --- Request -------------------------------------------------------------------------------

  @Test
  void requestIsStoredPendingForTheSynchronizedProfile() {
    when(repository.findByKeycloakId(KEYCLOAK_ID)).thenReturn(Optional.empty());

    OrganizadorComResponsavel result = solicitar("11.222.333/0001-81");

    ArgumentCaptor<Organizador> stored = ArgumentCaptor.forClass(Organizador.class);
    verify(repository).insert(stored.capture());
    assertThat(stored.getValue().usuarioId()).isEqualTo(ana.id());
    assertThat(stored.getValue().estado()).isEqualTo(EstadoOrganizador.PENDENTE);
    assertThat(stored.getValue().cnpj().value()).isEqualTo("11222333000181");
    assertThat(stored.getValue().solicitadoEm()).isEqualTo(NOW);
    assertThat(result.organizador()).isEqualTo(stored.getValue());
    assertThat(result.responsavel())
        .isEqualTo(new Responsavel(KEYCLOAK_ID, "Ana Souza", ana.email()));
    verifyNoInteractions(roleAdmin);
  }

  @Test
  void secondRequestOfTheSamePersonIsRefused() {
    when(repository.findByKeycloakId(KEYCLOAK_ID)).thenReturn(Optional.of(stored(pendente())));

    assertThatThrownBy(() -> solicitar("04252011000110"))
        .isInstanceOf(SolicitacaoExistenteException.class);
    verify(repository, never()).insert(any());
  }

  @Test
  void repeatedCnpjIsRefused() {
    when(repository.findByKeycloakId(KEYCLOAK_ID)).thenReturn(Optional.empty());
    when(repository.existsByCnpj(any())).thenReturn(true);

    assertThatThrownBy(() -> solicitar("11.222.333/0001-81"))
        .isInstanceOf(CnpjDuplicadoException.class);
    verify(repository, never()).insert(any());
  }

  @Test
  void invalidCnpjOrFieldsAreRefusedBeforeAnyCheck() {
    assertThatThrownBy(() -> solicitar("11.222.333/0001-82"))
        .isInstanceOf(CnpjInvalidoException.class);
    assertThatThrownBy(
            () ->
                service.solicitar(
                    KEYCLOAK_ID, "Ana Souza", "ana@example.com", "", "11222333000181", ""))
        .isInstanceOf(SolicitacaoInvalidaException.class);
    verify(repository, never()).insert(any());
    verify(repository, never()).existsByCnpj(any());
  }

  @Test
  void ownRequestIsFoundByTheAccount() {
    OrganizadorComResponsavel mine = stored(pendente());
    when(repository.findByKeycloakId(KEYCLOAK_ID)).thenReturn(Optional.of(mine));

    assertThat(service.minhaSolicitacao(KEYCLOAK_ID)).isEqualTo(mine);
  }

  @Test
  void personWithoutRequestGetsNotFound() {
    when(repository.findByKeycloakId(KEYCLOAK_ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.minhaSolicitacao(KEYCLOAK_ID))
        .isInstanceOf(SolicitacaoNaoEncontradaException.class);
  }

  @Test
  void listingIsDelegatedToTheRepository() {
    Pagina<OrganizadorComResponsavel> pagina = new Pagina<>(List.of(), 0, 1, 10);
    when(repository.list(EstadoOrganizador.PENDENTE, 1, 10)).thenReturn(pagina);

    assertThat(service.listar(EstadoOrganizador.PENDENTE, 1, 10)).isSameAs(pagina);
  }

  // --- Decisions -----------------------------------------------------------------------------

  @Test
  void approvalGrantsTheRoleBeforeStoringTheState() {
    Organizador pendente = pendente();
    when(repository.findById(pendente.id())).thenReturn(Optional.of(stored(pendente)));
    when(repository.updateDecision(any(), eq(EstadoOrganizador.PENDENTE))).thenReturn(true);

    OrganizadorComResponsavel result = service.aprovar(pendente.id());

    InOrder order = inOrder(roleAdmin, repository);
    order.verify(roleAdmin).grant(KEYCLOAK_ID, Papel.ORGANIZADOR);
    order.verify(repository).updateDecision(result.organizador(), EstadoOrganizador.PENDENTE);
    assertThat(result.organizador().estado()).isEqualTo(EstadoOrganizador.APROVADO);
    assertThat(result.organizador().decididoEm()).isEqualTo(NOW);
    verify(roleAdmin, never()).revoke(any(), any());
  }

  @Test
  void suspensionRevokesTheRoleBeforeStoringTheState() {
    Organizador aprovado = pendente().aprovar(NOW.minusSeconds(60));
    when(repository.findById(aprovado.id())).thenReturn(Optional.of(stored(aprovado)));
    when(repository.updateDecision(any(), eq(EstadoOrganizador.APROVADO))).thenReturn(true);

    OrganizadorComResponsavel result = service.suspender(aprovado.id());

    InOrder order = inOrder(roleAdmin, repository);
    order.verify(roleAdmin).revoke(KEYCLOAK_ID, Papel.ORGANIZADOR);
    order.verify(repository).updateDecision(result.organizador(), EstadoOrganizador.APROVADO);
    assertThat(result.organizador().estado()).isEqualTo(EstadoOrganizador.SUSPENSO);
    verify(roleAdmin, never()).grant(any(), any());
  }

  @Test
  void suspendedCanBeApprovedAgain() {
    Organizador suspenso = pendente().suspender(NOW.minusSeconds(60));
    when(repository.findById(suspenso.id())).thenReturn(Optional.of(stored(suspenso)));
    when(repository.updateDecision(any(), eq(EstadoOrganizador.SUSPENSO))).thenReturn(true);

    assertThat(service.aprovar(suspenso.id()).organizador().estado())
        .isEqualTo(EstadoOrganizador.APROVADO);
    verify(roleAdmin).grant(KEYCLOAK_ID, Papel.ORGANIZADOR);
  }

  @Test
  void unknownRequestIsNotFound() {
    UUID id = UUID.randomUUID();
    when(repository.findById(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.aprovar(id))
        .isInstanceOf(SolicitacaoNaoEncontradaException.class);
    verifyNoInteractions(roleAdmin);
  }

  @Test
  void invalidTransitionDoesNotTouchTheIdentityProvider() {
    Organizador aprovado = pendente().aprovar(NOW.minusSeconds(60));
    when(repository.findById(aprovado.id())).thenReturn(Optional.of(stored(aprovado)));

    assertThatThrownBy(() -> service.aprovar(aprovado.id()))
        .isInstanceOf(TransicaoInvalidaException.class);
    verifyNoInteractions(roleAdmin);
    verify(repository, never()).updateDecision(any(), any());
  }

  @Test
  void unavailableIdentityProviderStoresNothing() {
    Organizador pendente = pendente();
    when(repository.findById(pendente.id())).thenReturn(Optional.of(stored(pendente)));
    doThrow(new IdentityProviderUnavailableException("down", null))
        .when(roleAdmin)
        .grant(KEYCLOAK_ID, Papel.ORGANIZADOR);

    assertThatThrownBy(() -> service.aprovar(pendente.id()))
        .isInstanceOf(IdentityProviderUnavailableException.class);
    verify(repository, never()).updateDecision(any(), any());
  }

  @Test
  void lostRaceReconcilesTheRoleWithTheWinningDecision() {
    // Approval and suspension of the same pending request: the suspension was stored first.
    Organizador pendente = pendente();
    when(repository.findById(pendente.id()))
        .thenReturn(Optional.of(stored(pendente)))
        .thenReturn(Optional.of(stored(pendente.suspender(NOW))));
    when(repository.updateDecision(any(), eq(EstadoOrganizador.PENDENTE))).thenReturn(false);

    assertThatThrownBy(() -> service.aprovar(pendente.id()))
        .isInstanceOf(TransicaoInvalidaException.class);

    InOrder order = inOrder(roleAdmin);
    order.verify(roleAdmin).grant(KEYCLOAK_ID, Papel.ORGANIZADOR);
    order.verify(roleAdmin).revoke(KEYCLOAK_ID, Papel.ORGANIZADOR);
  }

  @Test
  void lostRaceAgainstTheSameKindOfDecisionKeepsTheRole() {
    // Two approvals of the same pending request: the other one was stored first.
    Organizador pendente = pendente();
    when(repository.findById(pendente.id()))
        .thenReturn(Optional.of(stored(pendente)))
        .thenReturn(Optional.of(stored(pendente.aprovar(NOW))));
    when(repository.updateDecision(any(), eq(EstadoOrganizador.PENDENTE))).thenReturn(false);

    assertThatThrownBy(() -> service.aprovar(pendente.id()))
        .isInstanceOf(TransicaoInvalidaException.class);

    verify(roleAdmin, times(2)).grant(KEYCLOAK_ID, Papel.ORGANIZADOR);
    verify(roleAdmin, never()).revoke(any(), any());
  }

  @Test
  void storageFailureUndoesTheRoleChangeAndPropagates() {
    Organizador aprovado = pendente().aprovar(NOW.minusSeconds(60));
    DataAccessResourceFailureException failure = new DataAccessResourceFailureException("db down");
    when(repository.findById(aprovado.id()))
        .thenReturn(Optional.of(stored(aprovado)))
        .thenThrow(failure);
    when(repository.updateDecision(any(), any())).thenThrow(failure);

    assertThatThrownBy(() -> service.suspender(aprovado.id())).isSameAs(failure);

    // The stored state cannot be read either: the role goes back to what it was (approved).
    InOrder order = inOrder(roleAdmin);
    order.verify(roleAdmin).revoke(KEYCLOAK_ID, Papel.ORGANIZADOR);
    order.verify(roleAdmin).grant(KEYCLOAK_ID, Papel.ORGANIZADOR);
  }

  @Test
  void failedReconciliationIsLoggedAndDoesNotHideTheOriginalError() {
    Organizador pendente = pendente();
    DataAccessResourceFailureException failure = new DataAccessResourceFailureException("db down");
    when(repository.findById(pendente.id()))
        .thenReturn(Optional.of(stored(pendente)))
        .thenReturn(Optional.of(stored(pendente)));
    when(repository.updateDecision(any(), any())).thenThrow(failure);
    doThrow(new IdentityProviderUnavailableException("down", null))
        .when(roleAdmin)
        .revoke(KEYCLOAK_ID, Papel.ORGANIZADOR);

    assertThatThrownBy(() -> service.aprovar(pendente.id())).isSameAs(failure);
    verify(roleAdmin).grant(KEYCLOAK_ID, Papel.ORGANIZADOR);
    verify(roleAdmin).revoke(KEYCLOAK_ID, Papel.ORGANIZADOR);
  }

  private OrganizadorComResponsavel solicitar(String cnpj) {
    return service.solicitar(
        KEYCLOAK_ID, "Ana Souza", "ana@example.com", "Produtora Sul Ltda", cnpj, "51 99999-0000");
  }

  private Organizador pendente() {
    return Organizador.solicitar(
        ana.id(), "Produtora Sul Ltda", "11222333000181", "51 99999-0000", NOW.minusSeconds(600));
  }

  private OrganizadorComResponsavel stored(Organizador organizador) {
    return new OrganizadorComResponsavel(
        organizador, new Responsavel(KEYCLOAK_ID, ana.nome(), ana.email()));
  }
}
