package br.pucrs.eventflow.inventario.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.inventario.domain.SolicitacaoReserva.QuantidadePista;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Scenarios of "Pedido de reserva válido" that do not depend on the inventory (400). */
class SolicitacaoReservaTest {

  static final UUID EVENTO = UUID.randomUUID();

  @Test
  void seatsAndStandingPlacesAreAccepted() {
    UUID setor = UUID.randomUUID();
    SolicitacaoReserva solicitacao =
        new SolicitacaoReserva(
            EVENTO, List.of(UUID.randomUUID()), List.of(new QuantidadePista(setor, 2)));

    assertThat(solicitacao.setoresPista()).containsExactly(setor);
  }

  @Test
  void missingListsMeanNoPlacesOfThatKind() {
    SolicitacaoReserva solicitacao =
        new SolicitacaoReserva(EVENTO, null, List.of(new QuantidadePista(UUID.randomUUID(), 1)));

    assertThat(solicitacao.assentoIds()).isEmpty();
  }

  @Test
  void requestWithoutPlacesIsInvalid() {
    assertInvalid(EVENTO, List.of(), List.of());
    assertInvalid(EVENTO, null, null);
  }

  @Test
  void requestWithoutEventIsInvalid() {
    assertInvalid(null, List.of(UUID.randomUUID()), List.of());
  }

  @Test
  void repeatedSeatIsInvalid() {
    UUID assento = UUID.randomUUID();
    assertInvalid(EVENTO, List.of(assento, assento), List.of());
  }

  @Test
  void quantityBelowOneIsInvalid() {
    assertInvalid(EVENTO, List.of(), List.of(new QuantidadePista(UUID.randomUUID(), 0)));
  }

  @Test
  void repeatedSectorIsInvalid() {
    UUID setor = UUID.randomUUID();
    assertInvalid(
        EVENTO, List.of(), List.of(new QuantidadePista(setor, 1), new QuantidadePista(setor, 2)));
  }

  @Test
  void upToTheMaximumOfPlacesIsAccepted() {
    List<UUID> assentos = seats(SolicitacaoReserva.MAX_LUGARES - 3);
    SolicitacaoReserva solicitacao =
        new SolicitacaoReserva(
            EVENTO, assentos, List.of(new QuantidadePista(UUID.randomUUID(), 3)));

    assertThat(solicitacao.assentoIds()).hasSize(SolicitacaoReserva.MAX_LUGARES - 3);
  }

  @Test
  void moreSeatsThanTheMaximumAreInvalid() {
    assertInvalid(EVENTO, seats(SolicitacaoReserva.MAX_LUGARES + 1), List.of());
  }

  @Test
  void moreStandingPlacesThanTheMaximumAreInvalid() {
    assertInvalid(
        EVENTO,
        List.of(),
        List.of(new QuantidadePista(UUID.randomUUID(), SolicitacaoReserva.MAX_LUGARES + 1)));
  }

  @Test
  void seatsAndStandingPlacesCountTogetherForTheMaximum() {
    assertInvalid(
        EVENTO,
        seats(SolicitacaoReserva.MAX_LUGARES),
        List.of(new QuantidadePista(UUID.randomUUID(), 1)));
  }

  @Test
  void hugeQuantitiesAreInvalidWithoutOverflow() {
    assertInvalid(
        EVENTO,
        List.of(),
        List.of(
            new QuantidadePista(UUID.randomUUID(), Integer.MAX_VALUE),
            new QuantidadePista(UUID.randomUUID(), Integer.MAX_VALUE)));
  }

  @Test
  void standingPlacesWithoutSectorAreInvalid() {
    assertInvalid(EVENTO, List.of(), List.of(new QuantidadePista(null, 1)));
    List<QuantidadePista> withNull = new ArrayList<>();
    withNull.add(null);
    assertInvalid(EVENTO, List.of(), withNull);
  }

  private static List<UUID> seats(int count) {
    List<UUID> assentos = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      assentos.add(UUID.randomUUID());
    }
    return assentos;
  }

  private static void assertInvalid(
      UUID eventoId, List<UUID> assentos, List<QuantidadePista> pista) {
    assertThatThrownBy(() -> new SolicitacaoReserva(eventoId, assentos, pista))
        .isInstanceOf(InvalidReservationRequestException.class);
  }
}
