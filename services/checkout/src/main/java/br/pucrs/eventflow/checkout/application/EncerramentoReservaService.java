package br.pucrs.eventflow.checkout.application;

import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies to the order the end of its reservation in the Inventário (US-32): {@code
 * reservation.expired} and {@code reservation.cancelled} expire the order through the state machine
 * of US-27. Each message is recorded in {@code evento_processado} in the same transaction as its
 * effect, so a repeated message has no effect (design D2 and D3).
 */
@Service
public class EncerramentoReservaService {

  /** Name of this consumer in {@code evento_processado}; also its consumer group. */
  public static final String CONSUMIDOR = "checkout";

  private static final Logger LOG = LoggerFactory.getLogger(EncerramentoReservaService.class);

  private final EventoProcessadoRepository eventosProcessados;
  private final PedidoRepository pedidos;
  private final PedidoService pedidoService;
  private final Clock clock;

  /** Creates the use case over the processed messages, the orders and their state machine. */
  public EncerramentoReservaService(
      EventoProcessadoRepository eventosProcessados,
      PedidoRepository pedidos,
      PedidoService pedidoService,
      Clock clock) {
    this.eventosProcessados = eventosProcessados;
    this.pedidos = pedidos;
    this.pedidoService = pedidoService;
    this.clock = clock;
  }

  /**
   * Applies {@code motivo} to the order of the reservation, once per message. A reservation without
   * an order (the customer never went to the checkout) is recorded and has no effect. A rejected
   * transition (the order is already PAGO or EXPIRADO) is recorded in the history by the state
   * machine, which is how a race between payment and expiration shows up on this side.
   *
   * @return the history entry, or empty when the message is a repeat or the reservation has no
   *     order
   */
  @Transactional
  public Optional<TransicaoPedido> encerrar(
      String eventId, String origem, UUID reservaId, MotivoTransicao motivo) {
    Instant agora = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    if (!eventosProcessados.registrarSeNovo(CONSUMIDOR, eventId, origem, agora)) {
      LOG.debug("Ignoring repeated message {} from {}", eventId, origem);
      return Optional.empty();
    }
    Optional<UUID> pedidoId = pedidos.findIdByReservaId(reservaId);
    if (pedidoId.isEmpty()) {
      LOG.debug("Reservation {} has no order; message {} has no effect", reservaId, eventId);
      return Optional.empty();
    }
    return Optional.of(pedidoService.transicionar(pedidoId.get(), motivo));
  }
}
