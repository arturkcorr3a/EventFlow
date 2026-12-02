package br.pucrs.eventflow.checkout.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/** Scenarios of outbox-checkout about the relay cycle, without database or broker. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OutboxRelayServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

  @Mock OutboxRepository outbox;
  @Mock PublicadorMensagens publicador;
  @Mock OutboxRelayLock lock;

  @BeforeEach
  void lockIsFree() {
    when(lock.tryAcquire()).thenReturn(true);
  }

  private OutboxRelayService service() {
    return new OutboxRelayService(outbox, publicador, lock, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static MensagemOutbox msg(long seq) {
    return new MensagemOutbox(
        UUID.randomUUID(), seq, "PEDIDO", UUID.randomUUID(), "order.status-changed", "{}", NOW);
  }

  @Test
  void publishesInOrderAndMarksEachAfterTheBrokerConfirmed() {
    MensagemOutbox a = msg(1);
    MensagemOutbox b = msg(2);
    MensagemOutbox c = msg(3);
    when(outbox.reservarPendentes(OutboxRelayService.BATCH_SIZE)).thenReturn(List.of(a, b, c));

    assertThat(service().publicarPendentes()).isEqualTo(3);

    InOrder ordem = inOrder(lock, publicador, outbox);
    ordem.verify(lock).tryAcquire();
    ordem.verify(publicador).publicar(a);
    ordem.verify(outbox).marcarPublicada(a.id(), NOW);
    ordem.verify(publicador).publicar(b);
    ordem.verify(outbox).marcarPublicada(b.id(), NOW);
    ordem.verify(publicador).publicar(c);
    ordem.verify(outbox).marcarPublicada(c.id(), NOW);
  }

  @Test
  void stopsAtTheFirstFailureKeepingWhatWasConfirmed() {
    MensagemOutbox a = msg(1);
    MensagemOutbox b = msg(2);
    MensagemOutbox c = msg(3);
    when(outbox.reservarPendentes(OutboxRelayService.BATCH_SIZE)).thenReturn(List.of(a, b, c));
    doThrow(new IllegalStateException("kafka down")).when(publicador).publicar(b);

    assertThat(service().publicarPendentes()).isEqualTo(1);

    verify(outbox).marcarPublicada(a.id(), NOW);
    verify(outbox, never()).marcarPublicada(b.id(), NOW);
    verify(publicador, never()).publicar(c);
    verify(outbox, never()).marcarPublicada(c.id(), NOW);
  }

  @Test
  void rowWithoutTopicStaysPendingAndBlocksTheRest() {
    MensagemOutbox a = msg(1);
    MensagemOutbox b = msg(2);
    when(outbox.reservarPendentes(OutboxRelayService.BATCH_SIZE)).thenReturn(List.of(a, b));
    doThrow(new IllegalStateException("No topic for aggregate type OUTRO"))
        .when(publicador)
        .publicar(a);

    assertThat(service().publicarPendentes()).isZero();

    verify(outbox, never()).marcarPublicada(any(UUID.class), any(Instant.class));
    verify(publicador, never()).publicar(b);
  }

  @Test
  void nothingPendingDoesNothing() {
    when(outbox.reservarPendentes(anyInt())).thenReturn(List.of());

    assertThat(service().publicarPendentes()).isZero();

    verifyNoInteractions(publicador);
  }

  @Test
  void anotherInstanceHoldingTheLockSkipsTheCycle() {
    when(lock.tryAcquire()).thenReturn(false);

    assertThat(service().publicarPendentes()).isZero();

    verifyNoInteractions(outbox, publicador);
  }
}
