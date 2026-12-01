package br.pucrs.eventflow.inventario.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OutboxRelayServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

  @Mock OutboxRepository outbox;
  @Mock PublicadorMensagens publicador;

  private OutboxRelayService service() {
    return new OutboxRelayService(outbox, publicador, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static MensagemOutbox msg(long seq) {
    return new MensagemOutbox(
        UUID.randomUUID(), seq, "EVENTO", UUID.randomUUID(), "event.published", "{}", NOW);
  }

  @Test
  void publishesInOrderAndMarksEachAfterTheBrokerConfirmed() {
    MensagemOutbox a = msg(1);
    MensagemOutbox b = msg(2);
    when(outbox.reservarPendentes(OutboxRelayService.BATCH_SIZE)).thenReturn(List.of(a, b));

    assertThat(service().publicarPendentes()).isEqualTo(2);

    InOrder ordem = inOrder(publicador, outbox);
    ordem.verify(publicador).publicar(a);
    ordem.verify(outbox).marcarPublicada(a.id(), NOW);
    ordem.verify(publicador).publicar(b);
    ordem.verify(outbox).marcarPublicada(b.id(), NOW);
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
  void nothingPendingDoesNothing() {
    when(outbox.reservarPendentes(any(Integer.class))).thenReturn(List.of());

    assertThat(service().publicarPendentes()).isZero();
  }
}
