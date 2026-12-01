package br.pucrs.eventflow.inventario.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Creation of a reservation and the rules of the event, sector and seat records. */
class ReservaTest {

  static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  static final UUID EVENTO = UUID.randomUUID();
  static final UUID CLIENTE = UUID.randomUUID();

  @Test
  void newReservationIsActiveAndExpiresTenMinutesLater() {
    Reserva reserva = Reserva.create(EVENTO, CLIENTE, List.of(item("100.00")), NOW);

    assertThat(reserva.estado()).isEqualTo(EstadoReserva.ATIVA);
    assertThat(reserva.criadaEm()).isEqualTo(NOW);
    assertThat(reserva.expiraEm()).isEqualTo(Instant.parse("2026-12-01T12:10:00Z"));
    assertThat(reserva.encerradaEm()).isNull();
  }

  @Test
  void totalIsTheSumOfTheItems() {
    Reserva reserva = Reserva.create(EVENTO, CLIENTE, List.of(item("100.00"), item("150.50")), NOW);

    assertThat(reserva.valorTotal()).isEqualByComparingTo("250.50");
  }

  @Test
  void ownerIsTheCustomer() {
    Reserva reserva = Reserva.create(EVENTO, CLIENTE, List.of(item("1.00")), NOW);

    assertThat(reserva.isOwnedBy(CLIENTE)).isTrue();
    assertThat(reserva.isOwnedBy(UUID.randomUUID())).isFalse();
  }

  @Test
  void reservationWithoutItemsIsRejected() {
    assertThatThrownBy(() -> Reserva.create(EVENTO, CLIENTE, List.of(), NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void itemTakesSectorAndPriceFromTheBatch() {
    Lote lote = AlocacaoLotesTest.lote(1, "80.00", 5);
    UUID assento = UUID.randomUUID();

    ReservaItem item = ReservaItem.of(lote, assento);

    assertThat(item.setorId()).isEqualTo(lote.setorId());
    assertThat(item.loteId()).isEqualTo(lote.id());
    assertThat(item.assentoId()).isEqualTo(assento);
    assertThat(item.precoUnitario()).isEqualByComparingTo("80.00");
  }

  @Test
  void onlyFreeSeatsCanBeReserved() {
    UUID setor = UUID.randomUUID();
    assertThat(new Assento(UUID.randomUUID(), setor, EVENTO, EstadoAssento.LIVRE).isFree())
        .isTrue();
    assertThat(new Assento(UUID.randomUUID(), setor, EVENTO, EstadoAssento.RESERVADO).isFree())
        .isFalse();
    assertThat(new Assento(UUID.randomUUID(), setor, EVENTO, EstadoAssento.VENDIDO).isFree())
        .isFalse();
    assertThat(new Setor(setor, EVENTO, TipoSetor.PISTA).tipo()).isEqualTo(TipoSetor.PISTA);
  }

  static ReservaItem item(String preco) {
    return new ReservaItem(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, new BigDecimal(preco));
  }
}
