package br.pucrs.eventflow.checkout.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The creation of an order completes its Idempotency-Key inside its own transaction (US-28, design
 * D5): the key is completed if, and only if, the order is stored.
 */
class PedidoServiceIdempotencyTest {

  final PedidoRepository pedidos = mock(PedidoRepository.class);
  final OutboxRepository outbox = mock(OutboxRepository.class);
  final Inventario inventario = mock(Inventario.class);
  final RecordingTransaction transaction = new RecordingTransaction();
  final PedidoService service =
      new PedidoService(
          pedidos, outbox, inventario, transaction, Clock.fixed(Fixtures.NOW, ZoneOffset.UTC));

  @Test
  void completionRunsInsideTheTransactionWithTheCreatedOrder() {
    givenAnActiveReservation();
    List<PedidoDetalhado> completed = new ArrayList<>();
    List<Boolean> insideTransaction = new ArrayList<>();

    PedidoDetalhado criado =
        service.criar(
            Fixtures.cliente(),
            PedidoServiceTest.RESERVA,
            PedidoServiceTest.TOKEN,
            result -> {
              completed.add(result);
              insideTransaction.add(transaction.active);
            });

    assertThat(completed).containsExactly(criado);
    assertThat(insideTransaction).containsExactly(true);
    verify(pedidos).insert(criado.pedido());
  }

  @Test
  void failedCompletionFailsTheTransaction() {
    givenAnActiveReservation();

    assertThatThrownBy(
            () ->
                service.criar(
                    Fixtures.cliente(),
                    PedidoServiceTest.RESERVA,
                    PedidoServiceTest.TOKEN,
                    result -> {
                      throw new IllegalStateException("taken over");
                    }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(transaction.rolledBack).isTrue();
  }

  @Test
  void refusedCreationNeverCompletes() {
    when(pedidos.existsByReservaId(PedidoServiceTest.RESERVA)).thenReturn(true);
    List<PedidoDetalhado> completed = new ArrayList<>();

    assertThatThrownBy(
            () ->
                service.criar(
                    Fixtures.cliente(),
                    PedidoServiceTest.RESERVA,
                    PedidoServiceTest.TOKEN,
                    completed::add))
        .isInstanceOf(PedidoJaExisteException.class);
    assertThat(completed).isEmpty();
    verify(pedidos, never()).insert(any());
  }

  private void givenAnActiveReservation() {
    when(inventario.findReserva(PedidoServiceTest.RESERVA, PedidoServiceTest.TOKEN))
        .thenReturn(PedidoServiceTest.reserva("ATIVA", 600));
    when(inventario.findEvento(PedidoServiceTest.EVENTO))
        .thenReturn(Optional.of(PedidoServiceTest.evento()));
  }

  /** Runs the callback in place and records whether it ran and whether it failed. */
  static final class RecordingTransaction implements TransactionOperations {

    boolean active;
    boolean rolledBack;

    @Override
    public <T> T execute(TransactionCallback<T> action) {
      TransactionStatus status = new SimpleTransactionStatus();
      active = true;
      try {
        return action.doInTransaction(status);
      } catch (RuntimeException e) {
        rolledBack = true;
        throw e;
      } finally {
        active = false;
      }
    }
  }
}
