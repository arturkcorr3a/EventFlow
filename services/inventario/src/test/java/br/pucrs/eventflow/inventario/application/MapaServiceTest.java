package br.pucrs.eventflow.inventario.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.inventario.domain.AssentoEmUsoException;
import br.pucrs.eventflow.inventario.domain.ConflitoDeLoteException;
import br.pucrs.eventflow.inventario.domain.DadosEvento;
import br.pucrs.eventflow.inventario.domain.DefinicaoSetor;
import br.pucrs.eventflow.inventario.domain.EstadoAssento;
import br.pucrs.eventflow.inventario.domain.EstadoEvento;
import br.pucrs.eventflow.inventario.domain.Evento;
import br.pucrs.eventflow.inventario.domain.MapaAtual;
import br.pucrs.eventflow.inventario.domain.MapaInvalidoException;
import br.pucrs.eventflow.inventario.domain.TipoSetor;
import br.pucrs.eventflow.inventario.domain.TransicaoInvalidaException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MapaServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  private static final UUID OWNER = UUID.randomUUID();

  @Mock EventoRepository eventos;
  @Mock MapaRepository mapas;
  @Mock LoteRepository lotes;
  @Mock CatalogoInvalidador catalogo;

  MapaService service;

  @BeforeEach
  void setUp() {
    service = new MapaService(eventos, mapas, lotes, Clock.fixed(NOW, ZoneOffset.UTC), catalogo);
  }

  private static final List<DefinicaoSetor> PISTA =
      List.of(new DefinicaoSetor("Pista", "PISTA", 100, null, null));

  private Evento event(EstadoEvento estado, Instant opening) {
    Evento e =
        new Evento(
            UUID.randomUUID(),
            OWNER,
            new DadosEvento("n", "d", "c", NOW.plusSeconds(99_999), "l", "c", opening),
            null,
            estado,
            NOW);
    when(eventos.buscar(e.id())).thenReturn(Optional.of(e));
    when(mapas.carregarBloqueando(e.id())).thenReturn(new MapaAtual(List.of()));
    return e;
  }

  private static MapaAtual withReservedSeat() {
    return new MapaAtual(
        List.of(
            new MapaAtual.Setor(
                UUID.randomUUID(),
                "Plateia",
                TipoSetor.NUMERADO,
                1,
                List.of(
                    new MapaAtual.Fila(
                        UUID.randomUUID(),
                        "A",
                        List.of(
                            new MapaAtual.Assento(
                                UUID.randomUUID(), "2", EstadoAssento.RESERVADO)))))));
  }

  @Test
  void draftBeforeOpeningReplacesFreely() {
    Evento e = event(EstadoEvento.RASCUNHO, NOW.plusSeconds(60));
    when(mapas.carregarBloqueando(e.id())).thenReturn(withReservedSeat());

    service.definir(OWNER, e.id(), PISTA);

    verify(mapas).aplicar(any(), any(), any());
  }

  @Test
  void publishedEventCannotLoseReservedSeats() {
    Evento e = event(EstadoEvento.PUBLICADO, NOW.minusSeconds(60));
    when(mapas.carregarBloqueando(e.id())).thenReturn(withReservedSeat());

    assertThatThrownBy(() -> service.definir(OWNER, e.id(), PISTA))
        .isInstanceOfSatisfying(
            AssentoEmUsoException.class,
            ex -> assertThat(ex.assentos()).containsExactly("Plateia/A-2"));
    verify(mapas, never()).aplicar(any(), any(), any());
  }

  @Test
  void draftAfterTheOpeningDateIsProtectedToo() {
    Evento e = event(EstadoEvento.RASCUNHO, NOW.minusSeconds(1));
    when(mapas.carregarBloqueando(e.id())).thenReturn(withReservedSeat());

    assertThatThrownBy(() -> service.definir(OWNER, e.id(), PISTA))
        .isInstanceOf(AssentoEmUsoException.class);
  }

  @Test
  void openingExactlyNowCountsAsOpen() {
    Evento e = event(EstadoEvento.RASCUNHO, NOW);
    when(mapas.carregarBloqueando(e.id())).thenReturn(withReservedSeat());

    assertThatThrownBy(() -> service.definir(OWNER, e.id(), PISTA))
        .isInstanceOf(AssentoEmUsoException.class);
  }

  @Test
  void closedAndCancelledEventsRefuseNewMaps() {
    for (EstadoEvento estado : List.of(EstadoEvento.ENCERRADO, EstadoEvento.CANCELADO)) {
      Evento e = event(estado, NOW.minusSeconds(60));

      assertThatThrownBy(() -> service.definir(OWNER, e.id(), PISTA))
          .isInstanceOf(TransicaoInvalidaException.class);
    }
    verify(mapas, never()).aplicar(any(), any(), any());
  }

  @Test
  void invalidMapIsRefusedBeforeTouchingTheStorage() {
    Evento e = event(EstadoEvento.RASCUNHO, NOW.plusSeconds(60));

    assertThatThrownBy(() -> service.definir(OWNER, e.id(), List.of()))
        .isInstanceOf(MapaInvalidoException.class);
    verify(mapas, never()).carregarBloqueando(any());
  }

  @Test
  void otherOrganizersAndMissingEventsLookAlike() {
    Evento e = event(EstadoEvento.RASCUNHO, NOW.plusSeconds(60));

    assertThatThrownBy(() -> service.definir(UUID.randomUUID(), e.id(), PISTA))
        .isInstanceOf(EventoNaoEncontradoException.class);
    assertThatThrownBy(() -> service.consultar(UUID.randomUUID(), e.id()))
        .isInstanceOf(EventoNaoEncontradoException.class);
    assertThatThrownBy(() -> service.consultar(OWNER, UUID.randomUUID()))
        .isInstanceOf(EventoNaoEncontradoException.class);
  }

  @Test
  void readingWorksInAnyState() {
    Evento e = event(EstadoEvento.CANCELADO, NOW);
    when(mapas.resumo(e.id())).thenReturn(List.of());

    assertThat(service.consultar(OWNER, e.id())).isEmpty();
  }

  private MapaAtual withSector(UUID setorId, String nome, int capacidade) {
    return new MapaAtual(
        List.of(new MapaAtual.Setor(setorId, nome, TipoSetor.PISTA, capacidade, List.of())));
  }

  @Test
  void sectorCannotShrinkBelowItsLots() {
    Evento e = event(EstadoEvento.RASCUNHO, NOW.plusSeconds(60));
    UUID setor = UUID.randomUUID();
    when(mapas.carregarBloqueando(e.id())).thenReturn(withSector(setor, "Pista", 500));
    when(lotes.somaPorSetor(e.id())).thenReturn(Map.of(setor, 400));

    assertThatThrownBy(
            () ->
                service.definir(
                    OWNER, e.id(), List.of(new DefinicaoSetor("Pista", "PISTA", 300, null, null))))
        .isInstanceOfSatisfying(
            ConflitoDeLoteException.class,
            ex ->
                assertThat(ex.codigo())
                    .isEqualTo(ConflitoDeLoteException.Codigo.CAPACIDADE_ABAIXO_DOS_LOTES));
    verify(mapas, never()).aplicar(any(), any(), any());
  }

  @Test
  void sectorWithLotsCannotBeRemovedOrChangeType() {
    Evento e = event(EstadoEvento.RASCUNHO, NOW.plusSeconds(60));
    UUID setor = UUID.randomUUID();
    when(mapas.carregarBloqueando(e.id())).thenReturn(withSector(setor, "Pista", 500));
    when(lotes.somaPorSetor(e.id())).thenReturn(Map.of(setor, 10));

    assertThatThrownBy(
            () ->
                service.definir(
                    OWNER, e.id(), List.of(new DefinicaoSetor("Outra", "PISTA", 300, null, null))))
        .isInstanceOfSatisfying(
            ConflitoDeLoteException.class,
            ex ->
                assertThat(ex.codigo()).isEqualTo(ConflitoDeLoteException.Codigo.SETOR_COM_LOTES));
    assertThatThrownBy(
            () ->
                service.definir(
                    OWNER,
                    e.id(),
                    List.of(
                        new DefinicaoSetor(
                            "Pista", "NUMERADO", null, new DefinicaoSetor.Grade(2, 300), null))))
        .isInstanceOf(ConflitoDeLoteException.class);
  }

  @Test
  void sectorsWithoutLotsAndEnoughCapacityAreFine() {
    Evento e = event(EstadoEvento.RASCUNHO, NOW.plusSeconds(60));
    UUID setor = UUID.randomUUID();
    when(mapas.carregarBloqueando(e.id())).thenReturn(withSector(setor, "Pista", 500));
    when(lotes.somaPorSetor(e.id())).thenReturn(Map.of(setor, 400));

    service.definir(OWNER, e.id(), List.of(new DefinicaoSetor("Pista", "PISTA", 400, null, null)));

    verify(mapas).aplicar(any(), any(), any());
  }
}
