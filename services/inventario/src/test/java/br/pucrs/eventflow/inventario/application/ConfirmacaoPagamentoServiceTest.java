package br.pucrs.eventflow.inventario.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.inventario.application.ConfirmacaoPagamentoService.Resultado;
import br.pucrs.eventflow.inventario.domain.EstadoAssento;
import br.pucrs.eventflow.inventario.domain.EstadoReserva;
import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.ReservaItem;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** A paid order turned into a sale, or recorded as a conflict (US-32, design D5 and D6). */
@ExtendWith(OutputCaptureExtension.class)
class ConfirmacaoPagamentoServiceTest {

  static final Instant CRIADA = Instant.parse("2026-12-01T12:00:00Z");
  static final Instant NOW = CRIADA.plusSeconds(120);
  static final String TOPIC = "checkout.pedidos";

  final EventoProcessadoRepository eventosProcessados = mock(EventoProcessadoRepository.class);
  final ReservaRepository reservas = mock(ReservaRepository.class);
  final AssentoRepository mapa = mock(AssentoRepository.class);
  final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
  final ConfirmacaoPagamentoService service = service(NOW);

  final UUID assentoB = UUID.fromString("00000000-0000-0000-0000-00000000000b");
  final UUID assentoA = UUID.fromString("00000000-0000-0000-0000-00000000000a");
  final UUID pedido = UUID.randomUUID();
  final String eventId = UUID.randomUUID().toString();

  @Test
  void openReservationIsConfirmedAndItsSeatsSold() {
    Reserva reserva = reserva();
    novo();
    when(reservas.lockById(reserva.id())).thenReturn(Optional.of(reserva));

    Resultado resultado = service.confirmar(eventId, TOPIC, pedido, reserva.id(), NOW);

    assertThat(resultado).isEqualTo(Resultado.CONFIRMADA);
    InOrder order = inOrder(eventosProcessados, reservas, mapa);
    order.verify(eventosProcessados).registrarSeNovo("inventario", eventId, TOPIC, NOW);
    order.verify(reservas).lockById(reserva.id());
    order.verify(mapa).lockAssentos(List.of(assentoA, assentoB));
    order
        .verify(mapa)
        .changeAssentos(
            List.of(assentoA, assentoB), EstadoAssento.RESERVADO, EstadoAssento.VENDIDO);
    ArgumentCaptor<Reserva> confirmada = ArgumentCaptor.forClass(Reserva.class);
    order.verify(reservas).confirm(confirmada.capture());
    assertThat(confirmada.getValue().estado()).isEqualTo(EstadoReserva.CONFIRMADA);
    assertThat(conflitos()).isZero();
  }

  @Test
  void standingOnlyReservationTouchesNoSeat() {
    Reserva reserva =
        Reserva.create(
            UUID.randomUUID(),
            UUID.randomUUID(),
            List.of(
                new ReservaItem(
                    UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, BigDecimal.TEN)),
            CRIADA);
    novo();
    when(reservas.lockById(reserva.id())).thenReturn(Optional.of(reserva));

    assertThat(service.confirmar(eventId, TOPIC, pedido, reserva.id(), NOW))
        .isEqualTo(Resultado.CONFIRMADA);
    verifyNoInteractions(mapa);
    verify(reservas).confirm(any());
  }

  @Test
  void repeatedMessageHasNoEffect() {
    when(eventosProcessados.registrarSeNovo(any(), any(), any(), any())).thenReturn(false);

    assertThat(service.confirmar(eventId, TOPIC, pedido, UUID.randomUUID(), NOW))
        .isEqualTo(Resultado.REPETIDA);
    verifyNoInteractions(reservas, mapa);
  }

  @Test
  void expiredReservationIsConflict(CapturedOutput output) {
    Reserva expirada = reserva().expire(CRIADA.plus(Reserva.DURACAO));
    novo();
    when(reservas.lockById(expirada.id())).thenReturn(Optional.of(expirada));

    assertThat(
            service(CRIADA.plus(Reserva.DURACAO).plusSeconds(1))
                .confirmar(eventId, TOPIC, pedido, expirada.id(), NOW))
        .isEqualTo(Resultado.CONFLITO);

    assertNothingSold();
    assertThat(conflitos("EXPIRADA")).isEqualTo(1.0);
    // The log line is plain text or ECS JSON depending on whether a Spring context configured
    // logging earlier in the same JVM, so only the level and the message are checked.
    String warning =
        output
            .getOut()
            .lines()
            .filter(line -> line.contains("Payment of order " + pedido + " not applied"))
            .findFirst()
            .orElseThrow();
    assertThat(warning).contains("WARN").contains("reservation " + expirada.id() + " is EXPIRADA");
  }

  @Test
  void cancelledReservationIsConflict() {
    Reserva cancelada = reserva().cancel(NOW);
    novo();
    when(reservas.lockById(cancelada.id())).thenReturn(Optional.of(cancelada));

    assertThat(service.confirmar(eventId, TOPIC, pedido, cancelada.id(), NOW))
        .isEqualTo(Resultado.CONFLITO);

    assertNothingSold();
    assertThat(conflitos("CANCELADA")).isEqualTo(1.0);
  }

  @Test
  void activeReservationPaidAtItsDeadlineIsConflict() {
    Reserva reserva = reserva();
    novo();
    when(reservas.lockById(reserva.id())).thenReturn(Optional.of(reserva));

    assertThat(
            service(reserva.expiraEm())
                .confirmar(eventId, TOPIC, pedido, reserva.id(), reserva.expiraEm()))
        .isEqualTo(Resultado.CONFLITO);

    assertNothingSold();
    assertThat(conflitos("ATIVA_VENCIDA")).isEqualTo(1.0);
  }

  @Test
  void paidInTimeButConsumedAfterTheDeadlineIsConfirmed() {
    Reserva reserva = reserva();
    novo();
    when(reservas.lockById(reserva.id())).thenReturn(Optional.of(reserva));
    Instant pagoEm = reserva.expiraEm().minusSeconds(10);

    Resultado resultado =
        service(reserva.expiraEm().plusSeconds(2))
            .confirmar(eventId, TOPIC, pedido, reserva.id(), pagoEm);

    assertThat(resultado).isEqualTo(Resultado.CONFIRMADA);
    verify(reservas).confirm(any());
    assertThat(conflitos()).isZero();
  }

  @Test
  void paidAfterTheDeadlineIsConflictEvenIfConsumedBeforeIt() {
    Reserva reserva = reserva();
    novo();
    when(reservas.lockById(reserva.id())).thenReturn(Optional.of(reserva));

    assertThat(
            service.confirmar(
                eventId, TOPIC, pedido, reserva.id(), reserva.expiraEm().plusSeconds(1)))
        .isEqualTo(Resultado.CONFLITO);

    assertNothingSold();
    assertThat(conflitos("ATIVA_VENCIDA")).isEqualTo(1.0);
  }

  @Test
  void missingReservationIsConflict() {
    novo();
    when(reservas.lockById(any())).thenReturn(Optional.empty());

    assertThat(service.confirmar(eventId, TOPIC, pedido, UUID.randomUUID(), NOW))
        .isEqualTo(Resultado.CONFLITO);

    verifyNoInteractions(mapa);
    assertThat(conflitos("NAO_ENCONTRADA")).isEqualTo(1.0);
  }

  @Test
  void alreadyConfirmedReservationIsNotConflict() {
    Reserva confirmada = reserva().confirm(NOW);
    novo();
    when(reservas.lockById(confirmada.id())).thenReturn(Optional.of(confirmada));

    assertThat(service.confirmar(eventId, TOPIC, pedido, confirmada.id(), NOW))
        .isEqualTo(Resultado.JA_CONFIRMADA);

    assertNothingSold();
    assertThat(conflitos()).isZero();
  }

  private ConfirmacaoPagamentoService service(Instant now) {
    return new ConfirmacaoPagamentoService(
        eventosProcessados, reservas, mapa, metrics, Clock.fixed(now, ZoneOffset.UTC));
  }

  private void novo() {
    when(eventosProcessados.registrarSeNovo(any(), any(), any(), any())).thenReturn(true);
  }

  private void assertNothingSold() {
    verifyNoInteractions(mapa);
    verify(reservas, never()).confirm(any());
    verify(reservas, never()).close(any());
  }

  private double conflitos(String estado) {
    return metrics
        .get(ConfirmacaoPagamentoService.CONFLITO_METRIC)
        .tag("estado", estado)
        .counter()
        .count();
  }

  private double conflitos() {
    return metrics.find(ConfirmacaoPagamentoService.CONFLITO_METRIC).counters().stream()
        .mapToDouble(counter -> counter.count())
        .sum();
  }

  /** An active reservation with two seats (listed out of order) and a standing place. */
  private Reserva reserva() {
    return Reserva.create(
        UUID.randomUUID(),
        UUID.randomUUID(),
        List.of(
            new ReservaItem(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), assentoB, BigDecimal.ONE),
            new ReservaItem(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), assentoA, BigDecimal.ONE),
            new ReservaItem(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, BigDecimal.TEN)),
        CRIADA);
  }
}
