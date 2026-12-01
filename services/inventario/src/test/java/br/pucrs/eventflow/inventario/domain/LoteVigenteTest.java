package br.pucrs.eventflow.inventario.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The rule behind "when a lot sells out or expires, the next one goes on sale". */
class LoteVigenteTest {

  private static final Instant T0 = Instant.parse("2026-12-01T12:00:00Z");
  private static final UUID SETOR = UUID.randomUUID();

  /** A lot from {@code from} to {@code to} (hours after T0) with {@code left} of 100 available. */
  private static Lote lote(String nome, int from, int to, int left) {
    return new Lote(
        UUID.randomUUID(),
        SETOR,
        nome,
        0,
        new BigDecimal("50.00"),
        100,
        left,
        T0.plusSeconds(from * 3600L),
        T0.plusSeconds(to * 3600L));
  }

  private static Instant at(double hours) {
    return T0.plusSeconds((long) (hours * 3600));
  }

  private static String name(Optional<Lote> lote) {
    return lote.map(Lote::nome).orElse("-");
  }

  @Test
  void firstLotIsOnSaleOnceItsPeriodStarted() {
    List<Lote> lotes = List.of(lote("1", 0, 10, 100), lote("2", 10, 20, 100));

    assertThat(name(LoteVigente.de(lotes, at(1)))).isEqualTo("1");
  }

  @Test
  void nothingIsOnSaleBeforeTheFirstLotStarts() {
    List<Lote> lotes = List.of(lote("1", 5, 10, 100));

    assertThat(name(LoteVigente.de(lotes, at(1)))).isEqualTo("-");
  }

  @Test
  void theStartInstantItselfIsOnSaleAndTheEndInstantIsNot() {
    List<Lote> lotes = List.of(lote("1", 0, 10, 100), lote("2", 10, 20, 100));

    assertThat(name(LoteVigente.de(lotes, at(0)))).isEqualTo("1");
    assertThat(name(LoteVigente.de(lotes, at(10)))).isEqualTo("2");
  }

  @Test
  void soldOutLotReleasesTheNextOneBeforeItsStart() {
    List<Lote> lotes = List.of(lote("1", 0, 10, 0), lote("2", 48, 96, 100));

    assertThat(name(LoteVigente.de(lotes, at(2)))).isEqualTo("2");
  }

  @Test
  void expiredLotYieldsToTheNextOneThatAlreadyStarted() {
    List<Lote> lotes = List.of(lote("1", 0, 10, 40), lote("2", 10, 20, 100));

    assertThat(name(LoteVigente.de(lotes, at(10.5)))).isEqualTo("2");
  }

  @Test
  void expiredLotWithGapLeavesNothingOnSaleUntilTheNextStarts() {
    List<Lote> lotes = List.of(lote("1", 0, 10, 40), lote("2", 11, 20, 100));

    assertThat(name(LoteVigente.de(lotes, at(10.5)))).isEqualTo("-");
    assertThat(name(LoteVigente.de(lotes, at(11)))).isEqualTo("2");
  }

  @Test
  void allSoldOutOrExpiredMeansNothingOnSale() {
    List<Lote> lotes = List.of(lote("1", 0, 10, 0), lote("2", 10, 20, 30), lote("3", 20, 30, 0));

    assertThat(name(LoteVigente.de(lotes, at(25)))).isEqualTo("-");
    assertThat(name(LoteVigente.de(List.of(), at(1)))).isEqualTo("-");
  }

  @Test
  void chainOfSoldOutLotsReachesTheFirstOneWithTickets() {
    List<Lote> lotes =
        List.of(
            lote("1", 0, 10, 0),
            lote("2", 10, 20, 0),
            lote("3", 20, 30, 7),
            lote("4", 30, 40, 100));

    assertThat(name(LoteVigente.de(lotes, at(1)))).isEqualTo("3");
  }

  @Test
  void lotThatSoldOutAfterAnExpiredOneStillReleasesTheNext() {
    List<Lote> lotes = List.of(lote("1", 0, 10, 40), lote("2", 10, 20, 0), lote("3", 40, 50, 100));

    assertThat(name(LoteVigente.de(lotes, at(12)))).isEqualTo("3");
  }

  @Test
  void expiredLotAfterSoldOutOneBreaksTheChainAndWaitsForTheNextStart() {
    List<Lote> lotes = List.of(lote("1", 0, 10, 0), lote("2", 10, 20, 50), lote("3", 40, 50, 100));

    assertThat(name(LoteVigente.de(lotes, at(25)))).isEqualTo("-");
  }

  @Test
  void orderIsByStartOfSaleNotByListOrder() {
    List<Lote> lotes = List.of(lote("B", 10, 20, 100), lote("A", 0, 10, 100));

    assertThat(name(LoteVigente.de(lotes, at(1)))).isEqualTo("A");
  }

  @Test
  void ticketsReturnedToSoldOutLotPutItBackOnSale() {
    Lote first = lote("1", 0, 10, 0);
    Lote second = lote("2", 10, 20, 100);
    assertThat(name(LoteVigente.de(List.of(first, second), at(1)))).isEqualTo("2");

    Lote restored =
        new Lote(
            first.id(),
            SETOR,
            "1",
            0,
            first.preco(),
            100,
            3,
            first.inicioVenda(),
            first.fimVenda());

    assertThat(name(LoteVigente.de(List.of(restored, second), at(1)))).isEqualTo("1");
  }

  @Test
  void situationsOfEachLot() {
    Lote sold = lote("sold", 0, 10, 0);
    Lote onSale = lote("on", 0, 10, 50);
    Lote later = lote("later", 20, 30, 100);
    Lote past = lote("past", -20, -10, 50);
    Optional<Lote> vigente = Optional.of(onSale);

    assertThat(LoteVigente.situacao(onSale, vigente, at(1))).isEqualTo(SituacaoLote.VIGENTE);
    assertThat(LoteVigente.situacao(sold, vigente, at(1))).isEqualTo(SituacaoLote.ESGOTADO);
    assertThat(LoteVigente.situacao(later, vigente, at(1))).isEqualTo(SituacaoLote.AGUARDANDO);
    assertThat(LoteVigente.situacao(past, vigente, at(1))).isEqualTo(SituacaoLote.ENCERRADO);
    assertThat(LoteVigente.situacao(later, Optional.empty(), at(1)))
        .isEqualTo(SituacaoLote.AGUARDANDO);
  }
}
