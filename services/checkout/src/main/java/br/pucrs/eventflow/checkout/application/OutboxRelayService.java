package br.pucrs.eventflow.checkout.application;

import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes the pending rows of the outbox, oldest first. Delivery is at-least-once: a row is
 * marked only after the broker confirmed it, so a crash in between republishes it.
 *
 * <p>Order per aggregate (US-31): rows go out one at a time in order of sequence, keyed by the
 * aggregate id, a cycle stops at the first failure, and only one instance publishes at a time.
 */
@Service
public class OutboxRelayService {

  static final int BATCH_SIZE = 50;

  private static final Logger LOG = LoggerFactory.getLogger(OutboxRelayService.class);

  private final OutboxRepository outbox;
  private final PublicadorMensagens publicador;
  private final OutboxRelayLock lock;
  private final Clock clock;

  /** Creates the relay over the outbox, the broker, the relay lock and the clock. */
  public OutboxRelayService(
      OutboxRepository outbox, PublicadorMensagens publicador, OutboxRelayLock lock, Clock clock) {
    this.outbox = outbox;
    this.publicador = publicador;
    this.lock = lock;
    this.clock = clock;
  }

  /**
   * Publishes one batch. Does nothing while another instance runs its cycle. Stops at the first
   * failure, keeping the rows already confirmed; the rest stays pending for the next cycle.
   *
   * @return how many rows were published
   */
  @Transactional
  public int publicarPendentes() {
    if (!lock.tryAcquire()) {
      LOG.debug("Outbox relay is running in another instance, skipping this cycle");
      return 0;
    }
    List<MensagemOutbox> pendentes = outbox.reservarPendentes(BATCH_SIZE);
    int publicadas = 0;
    for (MensagemOutbox mensagem : pendentes) {
      try {
        publicador.publicar(mensagem);
      } catch (RuntimeException e) {
        LOG.warn(
            "Outbox message {} ({}) not published, will retry: {}",
            mensagem.id(),
            mensagem.tipoEvento(),
            e.toString());
        break;
      }
      outbox.marcarPublicada(mensagem.id(), clock.instant());
      publicadas++;
    }
    return publicadas;
  }
}
