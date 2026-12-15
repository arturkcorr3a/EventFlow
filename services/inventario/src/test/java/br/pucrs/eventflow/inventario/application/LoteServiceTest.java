package br.pucrs.eventflow.inventario.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.inventario.application.LoteRepository.LoteComSetor;
import br.pucrs.eventflow.inventario.application.LoteRepository.SetorDoLote;
import br.pucrs.eventflow.inventario.domain.ConflitoDeLoteException;
import br.pucrs.eventflow.inventario.domain.DadosEvento;
import br.pucrs.eventflow.inventario.domain.DadosLote;
import br.pucrs.eventflow.inventario.domain.EstadoEvento;
import br.pucrs.eventflow.inventario.domain.Evento;
import br.pucrs.eventflow.inventario.domain.Lote;
import br.pucrs.eventflow.inventario.domain.LoteInvalidoException;
import br.pucrs.eventflow.inventario.domain.SituacaoLote;
import br.pucrs.eventflow.inventario.domain.TransicaoInvalidaException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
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
class LoteServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  private static final UUID OWNER = UUID.randomUUID();
  private static final UUID SETOR = UUID.randomUUID();

  @Mock EventoRepository eventos;
  @Mock LoteRepository lotes;
  @Mock CatalogoInvalidador catalogo;

  LoteService service;
  Evento evento;

  @BeforeEach
  void setUp() {
    service = new LoteService(eventos, lotes, Clock.fixed(NOW, ZoneOffset.UTC), catalogo);
    evento = event(EstadoEvento.RASCUNHO);
    when(lotes.bloquearSetor(evento.id(), SETOR))
        .thenReturn(Optional.of(new SetorDoLote(SETOR, "Pista", 500)));
  }

  private Evento event(EstadoEvento estado) {
    Evento e =
        new Evento(
            UUID.randomUUID(),
            OWNER,
            new DadosEvento("n", "d", "c", NOW.plusSeconds(99_999), "l", "c", NOW),
            null,
            estado,
            NOW);
    when(eventos.buscar(e.id())).thenReturn(Optional.of(e));
    return e;
  }

  private static DadosLote dados(int quantidade, int fromH, int toH) {
    return new DadosLote(
        SETOR,
        "Lote",
        new BigDecimal("40.00"),
        quantidade,
        NOW.plusSeconds(fromH * 3600L),
        NOW.plusSeconds(toH * 3600L));
  }

  private Lote stored(int quantidade, int disponivel, int fromH, int toH) {
    Lote l =
        new Lote(
            UUID.randomUUID(),
            SETOR,
            "L",
            1,
            BigDecimal.TEN,
            quantidade,
            disponivel,
            NOW.plusSeconds(fromH * 3600L),
            NOW.plusSeconds(toH * 3600L));
    when(lotes.buscar(evento.id(), l.id())).thenReturn(Optional.of(new LoteComSetor(l, "Pista")));
    when(lotes.listarDoEvento(evento.id())).thenReturn(List.of(new LoteComSetor(l, "Pista")));
    return l;
  }

  @Test
  void createStoresReordersAndReturnsTheListedLot() {
    when(lotes.lotesDoSetor(SETOR)).thenReturn(List.of());
    org.mockito.Mockito.doAnswer(
            inv -> {
              Lote l = inv.getArgument(0);
              when(lotes.buscar(evento.id(), l.id()))
                  .thenReturn(Optional.of(new LoteComSetor(l, "Pista")));
              when(lotes.listarDoEvento(evento.id()))
                  .thenReturn(List.of(new LoteComSetor(l, "Pista")));
              return null;
            })
        .when(lotes)
        .inserir(any());

    LoteService.LoteListado listado = service.criar(OWNER, evento.id(), dados(100, -1, 10));

    assertThat(listado.lote().quantidade()).isEqualTo(100);
    assertThat(listado.setorNome()).isEqualTo("Pista");
    assertThat(listado.situacao()).isEqualTo(SituacaoLote.VIGENTE);
    verify(lotes).reordenar(SETOR);
  }

  @Test
  void createRefusesWhatTheRulesRefuseAndStoresNothing() {
    Lote existing = stored(450, 450, 0, 5);
    when(lotes.lotesDoSetor(SETOR)).thenReturn(List.of(existing));

    assertThatThrownBy(() -> service.criar(OWNER, evento.id(), dados(100, 10, 20)))
        .isInstanceOfSatisfying(
            ConflitoDeLoteException.class,
            e ->
                assertThat(e.codigo())
                    .isEqualTo(ConflitoDeLoteException.Codigo.CAPACIDADE_EXCEDIDA));
    verify(lotes, never()).inserir(any());
  }

  @Test
  void sectorOfAnotherEventIsBadRequest() {
    UUID outro = UUID.randomUUID();
    when(lotes.bloquearSetor(evento.id(), outro)).thenReturn(Optional.empty());
    DadosLote d = new DadosLote(outro, "L", BigDecimal.ONE, 1, NOW, NOW.plusSeconds(60));

    assertThatThrownBy(() -> service.criar(OWNER, evento.id(), d))
        .isInstanceOf(LoteInvalidoException.class);
    assertThatThrownBy(
            () ->
                service.criar(
                    OWNER,
                    evento.id(),
                    new DadosLote(null, "L", BigDecimal.ONE, 1, NOW, NOW.plusSeconds(60))))
        .isInstanceOf(LoteInvalidoException.class);
  }

  @Test
  void ownershipAndEventStateAreChecked() {
    assertThatThrownBy(() -> service.criar(UUID.randomUUID(), evento.id(), dados(1, 0, 1)))
        .isInstanceOf(EventoNaoEncontradoException.class);
    assertThatThrownBy(() -> service.listar(UUID.randomUUID(), evento.id()))
        .isInstanceOf(EventoNaoEncontradoException.class);
    for (EstadoEvento estado : List.of(EstadoEvento.ENCERRADO, EstadoEvento.CANCELADO)) {
      Evento fechado = event(estado);
      assertThatThrownBy(() -> service.criar(OWNER, fechado.id(), dados(1, 0, 1)))
          .isInstanceOf(TransicaoInvalidaException.class);
    }
  }

  @Test
  void lotWithSalesCannotBeChangedOrRemoved() {
    Lote vendido = stored(100, 99, 0, 10);

    assertThatThrownBy(() -> service.alterar(OWNER, evento.id(), vendido.id(), dados(100, 0, 10)))
        .isInstanceOfSatisfying(
            ConflitoDeLoteException.class,
            e -> assertThat(e.codigo()).isEqualTo(ConflitoDeLoteException.Codigo.LOTE_COM_VENDAS));
    assertThatThrownBy(() -> service.remover(OWNER, evento.id(), vendido.id()))
        .isInstanceOf(ConflitoDeLoteException.class);
    verify(lotes, never()).atualizar(any());
    verify(lotes, never()).remover(any());
  }

  @Test
  void changingLotDoesNotCountItsOwnQuantityTwice() {
    Lote l = stored(300, 300, 0, 10);
    Lote other = stored(200, 200, 10, 20);
    when(lotes.lotesDoSetor(SETOR)).thenReturn(List.of(l, other));
    when(lotes.buscar(evento.id(), l.id())).thenReturn(Optional.of(new LoteComSetor(l, "Pista")));
    when(lotes.listarDoEvento(evento.id()))
        .thenReturn(List.of(new LoteComSetor(l, "Pista"), new LoteComSetor(other, "Pista")));

    service.alterar(OWNER, evento.id(), l.id(), dados(300, 0, 10));

    verify(lotes).atualizar(any());
    verify(lotes).reordenar(SETOR);
  }

  @Test
  void theSectorOfLotCannotChange() {
    Lote l = stored(10, 10, 0, 10);
    DadosLote outroSetor =
        new DadosLote(UUID.randomUUID(), "L", BigDecimal.ONE, 10, NOW, NOW.plusSeconds(60));

    assertThatThrownBy(() -> service.alterar(OWNER, evento.id(), l.id(), outroSetor))
        .isInstanceOf(LoteInvalidoException.class);
  }

  @Test
  void lotOfAnotherEventIsNotFound() {
    assertThatThrownBy(() -> service.remover(OWNER, evento.id(), UUID.randomUUID()))
        .isInstanceOf(EventoNaoEncontradoException.class);
    assertThatThrownBy(() -> service.alterar(OWNER, evento.id(), UUID.randomUUID(), dados(1, 0, 1)))
        .isInstanceOf(EventoNaoEncontradoException.class);
  }

  @Test
  void removeDeletesAndReorders() {
    Lote l = stored(10, 10, 0, 10);

    service.remover(OWNER, evento.id(), l.id());

    verify(lotes).remover(l.id());
    verify(lotes).reordenar(SETOR);
  }

  @Test
  void listShowsTheSituationOfEachLot() {
    Lote esgotado = stored(10, 0, -5, 0);
    Lote vigente =
        new Lote(
            UUID.randomUUID(),
            SETOR,
            "V",
            2,
            BigDecimal.ONE,
            10,
            5,
            NOW.minusSeconds(60),
            NOW.plusSeconds(3600));
    Lote futuro =
        new Lote(
            UUID.randomUUID(),
            SETOR,
            "F",
            3,
            BigDecimal.ONE,
            10,
            10,
            NOW.plusSeconds(7200),
            NOW.plusSeconds(9000));
    when(lotes.listarDoEvento(evento.id()))
        .thenReturn(
            List.of(
                new LoteComSetor(esgotado, "Pista"),
                new LoteComSetor(vigente, "Pista"),
                new LoteComSetor(futuro, "Pista")));

    List<LoteService.LoteListado> lista = service.listar(OWNER, evento.id());

    assertThat(lista)
        .extracting(LoteService.LoteListado::situacao)
        .containsExactly(SituacaoLote.ESGOTADO, SituacaoLote.VIGENTE, SituacaoLote.AGUARDANDO);
  }
}
