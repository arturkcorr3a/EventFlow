package br.pucrs.eventflow.inventario.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Scenarios of "Preço pelo lote vigente" (reserva-assentos spec) at the domain level. */
class AlocacaoLotesTest {

  static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  static final UUID SETOR = UUID.randomUUID();

  @Test
  void allPlacesGoToTheCurrentLotWhenItHasEnough() {
    Lote primeiro = lote(1, "100.00", 10);
    Lote segundo = lote(2, "150.00", 10);

    List<Lote> places = AlocacaoLotes.allocate(List.of(segundo, primeiro), 3, NOW).orElseThrow();

    assertThat(places).extracting(Lote::id).containsOnly(primeiro.id()).hasSize(3);
  }

  @Test
  void soldOutLotGivesWayToTheNextOne() {
    Lote primeiro = lote(1, "100.00", 1);
    Lote segundo = lote(2, "150.00", 10);

    List<Lote> places = AlocacaoLotes.allocate(List.of(primeiro, segundo), 2, NOW).orElseThrow();

    assertThat(places).extracting(Lote::id).containsExactly(primeiro.id(), segundo.id());
    assertThat(places).extracting(Lote::preco).containsExactly(bd("100.00"), bd("150.00"));
  }

  @Test
  void sellOutReleasesTheNextLotEvenBeforeItsStart() {
    Lote primeiro = lote(1, "100.00", 1);
    Lote futuro =
        lote(
            UUID.randomUUID(),
            "150.00",
            10,
            NOW.plus(Duration.ofDays(1)),
            NOW.plus(Duration.ofDays(5)));

    List<Lote> places = AlocacaoLotes.allocate(List.of(primeiro, futuro), 2, NOW).orElseThrow();

    assertThat(places).extracting(Lote::id).containsExactly(primeiro.id(), futuro.id());
  }

  @Test
  void soldOutLotIsSkipped() {
    Lote esgotado = lote(1, "100.00", 0);
    Lote segundo = lote(2, "150.00", 10);

    assertThat(AlocacaoLotes.allocate(List.of(esgotado, segundo), 1, NOW))
        .hasValueSatisfying(places -> assertThat(places.get(0).id()).isEqualTo(segundo.id()));
  }

  @Test
  void lotOutsideItsSalePeriodIsNotUsed() {
    Lote vencido =
        lote(UUID.randomUUID(), "100.00", 10, NOW.minus(Duration.ofDays(2)), NOW.minusSeconds(1));
    Lote futuro =
        lote(UUID.randomUUID(), "150.00", 10, NOW.plusSeconds(1), NOW.plus(Duration.ofDays(1)));

    assertThat(AlocacaoLotes.allocate(List.of(vencido, futuro), 1, NOW)).isEmpty();
  }

  @Test
  void saleStartsAtTheStartInstantAndEndsAtTheEndInstant() {
    Lote startsNow = lote(UUID.randomUUID(), "100.00", 10, NOW, NOW.plusSeconds(60));
    Lote endsNow = lote(UUID.randomUUID(), "100.00", 10, NOW.minusSeconds(60), NOW);

    assertThat(AlocacaoLotes.allocate(List.of(startsNow), 1, NOW)).isPresent();
    assertThat(AlocacaoLotes.allocate(List.of(endsNow), 1, NOW)).isEmpty();
  }

  @Test
  void notEnoughPlacesInAllLotsAllocatesNothing() {
    Lote primeiro = lote(1, "100.00", 2);
    Lote segundo = lote(2, "150.00", 1);

    assertThat(AlocacaoLotes.allocate(List.of(primeiro, segundo), 4, NOW)).isEmpty();
  }

  @Test
  void sectorWithoutLotsAllocatesNothing() {
    assertThat(AlocacaoLotes.allocate(List.of(), 1, NOW)).isEmpty();
  }

  @Test
  void quantityBelowOneIsRejected() {
    assertThatThrownBy(() -> AlocacaoLotes.allocate(List.of(lote(1, "1.00", 1)), 0, NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /** A lot on sale since {@code 10 - ordem} days ago, so that a lower ordem starts earlier. */
  static Lote lote(int ordem, String preco, int disponivel) {
    return lote(
        UUID.randomUUID(),
        preco,
        disponivel,
        NOW.minus(Duration.ofDays(10L - ordem)),
        NOW.plus(Duration.ofDays(30)));
  }

  static Lote lote(UUID id, String preco, int disponivel, Instant inicio, Instant fim) {
    return new Lote(
        id, SETOR, "Lote", 0, bd(preco), Math.max(disponivel, 1), disponivel, inicio, fim);
  }

  private static BigDecimal bd(String value) {
    return new BigDecimal(value);
  }
}
