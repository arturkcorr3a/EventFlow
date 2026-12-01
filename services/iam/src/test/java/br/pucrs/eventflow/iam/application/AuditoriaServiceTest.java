package br.pucrs.eventflow.iam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.iam.domain.AdminEvent;
import br.pucrs.eventflow.iam.domain.AuditoriaCredencial;
import br.pucrs.eventflow.iam.domain.TipoAuditoria;
import br.pucrs.eventflow.iam.domain.UserEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** Import with a cursor per feed (design D3 of US-17) and the limits of the search. */
class AuditoriaServiceTest {

  private static final Instant T0 = Instant.parse("2026-11-30T12:00:00Z");
  private static final UUID USER = UUID.randomUUID();

  private final IdentityEventSource source = mock(IdentityEventSource.class);
  private final AuditoriaRepository repository = mock(AuditoriaRepository.class);
  private final AuditoriaService service = new AuditoriaService(source, repository);

  @BeforeEach
  void emptyFeeds() {
    when(source.userEvents(any(), anyInt(), anyInt())).thenReturn(List.of());
    when(source.adminEvents(any(), anyInt(), anyInt())).thenReturn(List.of());
    when(repository.cursor(any())).thenReturn(Optional.empty());
    when(repository.append(any())).thenReturn(true);
  }

  @Test
  void firstImportReadsEverythingAndMovesTheCursorAfterStoring() {
    when(source.userEvents(null, 0, AuditoriaService.BATCH_SIZE))
        .thenReturn(List.of(login("e1", T0), login("e2", T0.plusSeconds(5))));

    int added = service.importEvents();

    assertThat(added).isEqualTo(2);
    InOrder order = inOrder(repository);
    order.verify(repository, times(2)).append(any());
    order.verify(repository).advanceCursor(EventFeed.USUARIO, T0.plusSeconds(5));
    verify(repository, never()).advanceCursor(eq(EventFeed.ADMIN), any());
  }

  @Test
  void nextImportStartsAtTheCursorOfEachFeed() {
    when(repository.cursor(EventFeed.USUARIO)).thenReturn(Optional.of(T0));
    when(repository.cursor(EventFeed.ADMIN)).thenReturn(Optional.of(T0.minusSeconds(60)));

    service.importEvents();

    verify(source).userEvents(T0, 0, AuditoriaService.BATCH_SIZE);
    verify(source).adminEvents(T0.minusSeconds(60), 0, AuditoriaService.BATCH_SIZE);
  }

  @Test
  void eventAlreadyImportedIsNotCountedAgain() {
    when(source.userEvents(any(), anyInt(), anyInt())).thenReturn(List.of(login("e1", T0)));
    when(repository.append(any())).thenReturn(false);

    assertThat(service.importEvents()).isZero();
    verify(repository).advanceCursor(EventFeed.USUARIO, T0);
  }

  @Test
  void fullBatchAsksForTheNextOne() {
    List<UserEvent> full =
        IntStream.range(0, AuditoriaService.BATCH_SIZE)
            .mapToObj(i -> login("e" + i, T0.plusMillis(i)))
            .toList();
    when(source.userEvents(null, 0, AuditoriaService.BATCH_SIZE)).thenReturn(full);
    when(source.userEvents(null, AuditoriaService.BATCH_SIZE, AuditoriaService.BATCH_SIZE))
        .thenReturn(List.of(login("last", T0.plusSeconds(10))));

    assertThat(service.importEvents()).isEqualTo(AuditoriaService.BATCH_SIZE + 1);
    verify(repository).advanceCursor(EventFeed.USUARIO, T0.plusSeconds(10));
  }

  @Test
  void importStopsAfterTheMaximumNumberOfBatches() {
    List<UserEvent> full = new ArrayList<>();
    for (int i = 0; i < AuditoriaService.BATCH_SIZE; i++) {
      full.add(login("same-" + i, T0));
    }
    when(source.userEvents(any(), anyInt(), anyInt())).thenReturn(full);
    when(repository.append(any())).thenReturn(false);

    service.importEvents();

    verify(source, times(AuditoriaService.MAX_BATCHES)).userEvents(any(), anyInt(), anyInt());
    verify(repository).advanceCursor(EventFeed.USUARIO, T0);
  }

  @Test
  void eventsLeftOutStillMoveTheCursor() {
    UserEvent codeToToken =
        new UserEvent("c1", T0.plusSeconds(3), "CODE_TO_TOKEN", USER, null, null, null, null);
    when(source.userEvents(any(), anyInt(), anyInt())).thenReturn(List.of(codeToToken));

    assertThat(service.importEvents()).isZero();
    verify(repository, never()).append(any());
    verify(repository).advanceCursor(EventFeed.USUARIO, T0.plusSeconds(3));
  }

  @Test
  void adminEventsBecomeRecordsOfTheAdminFeed() {
    AdminEvent role =
        new AdminEvent(
            "a1",
            T0,
            "CREATE",
            "REALM_ROLE_MAPPING",
            "users/" + USER + "/role-mappings/realm",
            List.of("ORGANIZADOR"),
            null,
            null,
            "10.0.0.1",
            Map.of());
    when(source.adminEvents(any(), anyInt(), anyInt())).thenReturn(List.of(role));

    assertThat(service.importEvents()).isEqualTo(1);
    ArgumentCaptor<AuditoriaCredencial> stored = ArgumentCaptor.forClass(AuditoriaCredencial.class);
    verify(repository).append(stored.capture());
    assertThat(stored.getValue().tipo()).isEqualTo(TipoAuditoria.ALTERACAO_PAPEL);
    verify(repository).advanceCursor(EventFeed.ADMIN, T0);
  }

  @Test
  void unavailableProviderKeepsTheCursorAndTheNextImportCatchesUp() {
    when(repository.cursor(EventFeed.USUARIO)).thenReturn(Optional.of(T0));
    when(source.userEvents(any(), anyInt(), anyInt()))
        .thenThrow(new IdentityProviderUnavailableException("down", null))
        .thenReturn(List.of(login("e1", T0.plusSeconds(30))));

    assertThatThrownBy(service::importEvents)
        .isInstanceOf(IdentityProviderUnavailableException.class);
    verify(repository, never()).advanceCursor(eq(EventFeed.USUARIO), any());
    // The other feed is still imported.
    verify(source).adminEvents(null, 0, AuditoriaService.BATCH_SIZE);

    assertThat(service.importEvents()).isEqualTo(1);
    verify(source, times(2)).userEvents(T0, 0, AuditoriaService.BATCH_SIZE);
    verify(repository).advanceCursor(EventFeed.USUARIO, T0.plusSeconds(30));
  }

  @Test
  void failureOfTheAdminFeedIsThrownAfterTheUserFeedWasImported() {
    when(source.userEvents(any(), anyInt(), anyInt())).thenReturn(List.of(login("e1", T0)));
    when(source.adminEvents(any(), anyInt(), anyInt()))
        .thenThrow(new IdentityProviderUnavailableException("down", null));

    assertThatThrownBy(service::importEvents)
        .isInstanceOf(IdentityProviderUnavailableException.class);
    verify(repository).advanceCursor(EventFeed.USUARIO, T0);
  }

  @Test
  void searchDelegatesWithinTheLimits() {
    AuditoriaFiltro filtro = new AuditoriaFiltro(null, null, null, null);
    Pagina<RegistroAuditoria> pagina = new Pagina<>(List.of(), 0, 0, 20);
    when(repository.search(filtro, 0, 20)).thenReturn(pagina);

    assertThat(service.search(filtro, 0, 20)).isSameAs(pagina);
    assertThat(service.search(filtro, 3, AuditoriaService.MAX_PAGE_SIZE)).isNull();
  }

  @Test
  void searchRefusesPagesOutOfTheLimits() {
    AuditoriaFiltro filtro = new AuditoriaFiltro(null, null, null, null);

    assertThatThrownBy(() -> service.search(filtro, -1, 20))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.search(filtro, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.search(filtro, 0, AuditoriaService.MAX_PAGE_SIZE + 1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void filterSplitsTheUserIntoIdOrEmailAndRefusesAnInvertedPeriod() {
    UUID id = UUID.randomUUID();
    assertThat(new AuditoriaFiltro(id.toString(), null, null, null).usuarioId()).contains(id);
    assertThat(new AuditoriaFiltro(id.toString(), null, null, null).usuarioEmail()).isEmpty();
    assertThat(new AuditoriaFiltro(" ana@example.com ", null, null, null).usuarioEmail())
        .contains("ana@example.com");
    assertThat(new AuditoriaFiltro("  ", null, null, null).usuario()).isNull();
    assertThat(new AuditoriaFiltro(null, null, null, null).usuarioId()).isEmpty();
    assertThat(new AuditoriaFiltro(null, null, T0, T0).de()).isEqualTo(T0);
    assertThatThrownBy(() -> new AuditoriaFiltro(null, null, T0.plusSeconds(1), T0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void pageCountsItsPages() {
    assertThat(new Pagina<>(List.of("a"), 3, 1, 2).totalPages()).isEqualTo(2);
    assertThat(new Pagina<>(List.of(), 0, 0, 20).totalPages()).isZero();
  }

  private static UserEvent login(String id, Instant time) {
    return new UserEvent(
        id, time, "LOGIN", USER, "172.17.0.1", null, "eventflow-spa", Map.of("username", "a@b.c"));
  }
}
