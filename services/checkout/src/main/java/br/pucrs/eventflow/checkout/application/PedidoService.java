package br.pucrs.eventflow.checkout.application;

import br.pucrs.eventflow.checkout.domain.DadosCliente;
import br.pucrs.eventflow.checkout.domain.DadosEvento;
import br.pucrs.eventflow.checkout.domain.ItemPedido;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import br.pucrs.eventflow.checkout.domain.Pedido;
import br.pucrs.eventflow.checkout.domain.ResultadoTransicao;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Creates orders from reservations, reads them and moves them through the state machine (US-27).
 * Every transition, accepted or rejected, goes through {@link #transicionar} or the creation, which
 * record the history and the outbox message in the same transaction as the change of state.
 */
@Service
public class PedidoService {

  private static final Logger LOG = LoggerFactory.getLogger(PedidoService.class);

  private final PedidoRepository pedidos;
  private final OutboxRepository outbox;
  private final Inventario inventario;
  private final TransactionOperations transaction;
  private final Clock clock;

  /** Creates the use case over the orders, the outbox, the Inventário and the clock. */
  public PedidoService(
      PedidoRepository pedidos,
      OutboxRepository outbox,
      Inventario inventario,
      TransactionOperations transaction,
      Clock clock) {
    this.pedidos = pedidos;
    this.outbox = outbox;
    this.inventario = inventario;
    this.transaction = transaction;
    this.clock = clock;
  }

  /**
   * Creates the order of a reservation of the customer and confirms it (CRIADO to RESERVADO), with
   * the copies of the customer, the event and the sectors (design D3 and D4). The Inventário is
   * read before the transaction starts, so that no database connection waits for it.
   *
   * @throws PedidoJaExisteException when the reservation already has an order
   * @throws ReservaNaoEncontradaException when the reservation does not exist
   * @throws ReservaDeOutroUsuarioException when it belongs to another user
   * @throws ReservaIndisponivelException when it is not active, past its deadline or its event is
   *     no longer in the catalog
   * @throws InventarioIndisponivelException when the Inventário cannot answer
   */
  public PedidoDetalhado criar(DadosCliente cliente, UUID reservaId, String accessToken) {
    return criar(cliente, reservaId, accessToken, IdempotentCompletion.none());
  }

  /**
   * Creates the order as {@link #criar(DadosCliente, UUID, String)} does and, inside the same
   * transaction, completes the {@code Idempotency-Key} of the request with it (US-28, design D5):
   * the key is completed if, and only if, the order is committed.
   *
   * @throws IllegalStateException when the completion fails because another request took the key
   *     over; nothing is stored
   */
  public PedidoDetalhado criar(
      DadosCliente cliente,
      UUID reservaId,
      String accessToken,
      IdempotentCompletion<PedidoDetalhado> completion) {
    if (pedidos.existsByReservaId(reservaId)) {
      throw new PedidoJaExisteException(reservaId);
    }
    Inventario.ReservaInventario reserva = inventario.findReserva(reservaId, accessToken);
    if (!reserva.isOpen(now())) {
      throw new ReservaIndisponivelException(
          "reservation " + reservaId + " is " + reserva.estado() + " until " + reserva.expiraEm());
    }
    Inventario.EventoInventario evento =
        inventario
            .findEvento(reserva.eventoId())
            .orElseThrow(
                () ->
                    new ReservaIndisponivelException(
                        "event " + reserva.eventoId() + " is not in the catalog"));
    List<ItemPedido> itens = items(reserva, evento);
    DadosEvento dadosEvento =
        new DadosEvento(evento.id(), evento.nome(), evento.dataHora(), evento.local());

    return transaction.execute(
        status -> {
          Instant agora = now();
          Pedido criado =
              Pedido.criar(reservaId, cliente, dadosEvento, reserva.expiraEm(), itens, agora);
          ResultadoTransicao resultado = criado.aplicar(MotivoTransicao.RESERVA_CONFIRMADA, agora);
          pedidos.insert(resultado.pedido());
          record(resultado);
          PedidoDetalhado detalhado =
              new PedidoDetalhado(resultado.pedido(), List.of(resultado.transicao()));
          completion.complete(detalhado);
          return detalhado;
        });
  }

  /**
   * The order with its history, for its customer.
   *
   * @throws PedidoNaoEncontradoException when it does not exist or belongs to another user
   */
  @Transactional(readOnly = true)
  public PedidoDetalhado find(UUID pedidoId, UUID userId) {
    Pedido pedido =
        pedidos
            .findById(pedidoId)
            .filter(found -> found.isOwnedBy(userId))
            .orElseThrow(() -> new PedidoNaoEncontradoException(pedidoId));
    return new PedidoDetalhado(pedido, pedidos.findHistorico(pedidoId));
  }

  /**
   * Applies a reason to an order (design D1, D2 and D6): the entry point of the payment (US-30) and
   * of the reservation events (US-32). The order is locked first, so that concurrent transitions
   * run one at a time. An accepted transition changes the state, records the history and writes the
   * event to the outbox; a rejected one only records the history, with {@code aceita = false}, and
   * a warning in the log. Neither is an exception, so the rejection is not rolled back.
   *
   * @return the history entry; {@code aceita()} says whether the order changed
   * @throws PedidoNaoEncontradoException when the order does not exist
   */
  @Transactional
  public TransicaoPedido transicionar(UUID pedidoId, MotivoTransicao motivo) {
    return transicionar(pedidoId, motivo, Duration.ZERO);
  }

  /**
   * Applies a reason as {@link #transicionar(UUID, MotivoTransicao)} does, with the confirmation
   * margin of an approved payment (US-30, design D1.2): {@code PAGAMENTO_APROVADO} is only accepted
   * until {@code expiraEm} minus {@code margemConfirmacao}.
   */
  @Transactional
  public TransicaoPedido transicionar(
      UUID pedidoId, MotivoTransicao motivo, Duration margemConfirmacao) {
    Pedido pedido =
        pedidos.lockById(pedidoId).orElseThrow(() -> new PedidoNaoEncontradoException(pedidoId));
    ResultadoTransicao resultado = pedido.aplicar(motivo, now(), margemConfirmacao);
    if (resultado.aceita()) {
      pedidos.updateEstado(resultado.pedido());
    }
    record(resultado);
    return resultado.transicao();
  }

  /** History in every case; event in the outbox and no warning only when accepted. */
  private void record(ResultadoTransicao resultado) {
    TransicaoPedido transicao = resultado.transicao();
    pedidos.insertTransicao(transicao);
    if (resultado.aceita()) {
      outbox.registrar(
          PedidoEventPayload.message(resultado.pedido(), transicao), transicao.ocorridoEm());
    } else {
      LOG.warn(
          "Rejected transition of order {} from {} to {} ({})",
          transicao.pedidoId(),
          transicao.origem(),
          transicao.destino(),
          transicao.motivo());
    }
  }

  /** One item per place of the reservation, with the name of its sector in the catalog. */
  private static List<ItemPedido> items(
      Inventario.ReservaInventario reserva, Inventario.EventoInventario evento) {
    return reserva.itens().stream()
        .map(
            item -> {
              String setorNome = evento.setores().get(item.setorId());
              if (setorNome == null) {
                throw new ReservaIndisponivelException(
                    "sector " + item.setorId() + " is not in the catalog");
              }
              // The Inventário does not expose the seat label (design, "Conflitos" 3).
              return ItemPedido.of(
                  item.setorId(), setorNome, item.assentoId(), null, item.precoUnitario());
            })
        .toList();
  }

  /** Truncated to the precision of PostgreSQL timestamps, so that stored values compare equal. */
  private Instant now() {
    return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
  }
}
