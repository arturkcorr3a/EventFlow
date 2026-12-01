package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.inventario.application.AssentoRepository;
import br.pucrs.eventflow.inventario.domain.Assento;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Scenario "Reserva disputando assentos que estão expirando" of the reserva-assentos spec (US-24):
 * a reservation locks only free seats, so it never holds a RESERVADO seat that the expiration needs
 * while it waits for the batches, and the two cannot deadlock.
 */
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class ReservaLockIT extends IntegrationTestSupport {

  @Test
  void reservationLocksOnlyTheFreeSeats() {
    UUID setor = setor(eventoOnSale(), "NUMERADO", 10);
    List<UUID> assentos = assentos(setor, 2);
    UUID livre = assentos.get(0);
    UUID reservado = assentos.get(1);
    setEstadoAssento(reservado, "RESERVADO");
    AssentoRepository mapa = SERVICE.getBean(AssentoRepository.class);
    TransactionTemplate tx =
        new TransactionTemplate(SERVICE.getBean(PlatformTransactionManager.class));

    tx.executeWithoutResult(
        status -> {
          List<Assento> locked = mapa.tryLockAssentos(assentos);

          assertThat(locked).extracting(Assento::id).containsExactly(livre);
          // Another connection, as the expiration worker would be: the RESERVADO seat is free to
          // lock, the free one is held by this transaction.
          assertThat(isLockedElsewhere(reservado)).isFalse();
          assertThat(isLockedElsewhere(livre)).isTrue();
        });
  }

  /** Whether another transaction holds the seat, checked from another thread and connection. */
  private static boolean isLockedElsewhere(UUID assentoId) {
    return CompletableFuture.supplyAsync(
            () -> {
              try {
                JDBC.sql("SELECT id FROM assento WHERE id = :id FOR UPDATE NOWAIT")
                    .param("id", assentoId)
                    .query(UUID.class)
                    .single();
                return false;
              } catch (RuntimeException e) {
                return true;
              }
            })
        .join();
  }
}
