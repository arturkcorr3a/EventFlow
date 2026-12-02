package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.EstadoAssento;
import br.pucrs.eventflow.inventario.domain.EstadoReserva;
import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.ReservaItem;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Turns a paid order into a sale (US-32): the reservation goes to CONFIRMADA and its seats to
 * VENDIDO, once per {@code order.paid} message. The deadline is judged by the {@code pagoEm} of the
 * event, not by the instant of the consumption (US-30, design D2). A payment for a reservation that
 * was not open when it was made is a conflict between payment and expiration: nothing is sold
 * again, the conflict is logged and counted, and the message is done (US-32, design D5 and D6). The
 * Checkout prevents it with its deadlines and refunds late approvals (US-30, design D1).
 */
@Service
public class ConfirmacaoPagamentoService {

  /** Name of this consumer in {@code evento_processado}; also its consumer group. */
  public static final String CONSUMIDOR = "inventario";

  /** Counter of payments that found the reservation closed, tagged with the state found. */
  public static final String CONFLITO_METRIC = "eventflow.reserva.pagamento.conflito";

  /**
   * State tag of a reservation still active whose payment was made at or after its deadline. The
   * label is kept from US-32, when it meant "consumed after the deadline" (US-30, design D2).
   */
  public static final String ATIVA_VENCIDA = "ATIVA_VENCIDA";

  /** State tag of a reservation that does not exist. */
  public static final String NAO_ENCONTRADA = "NAO_ENCONTRADA";

  private static final Logger LOG = LoggerFactory.getLogger(ConfirmacaoPagamentoService.class);

  private final EventoProcessadoRepository eventosProcessados;
  private final ReservaRepository reservas;
  private final AssentoRepository mapa;
  private final MeterRegistry metrics;
  private final Clock clock;

  /** Creates the use case over the processed messages, the reservations, the seats and metrics. */
  public ConfirmacaoPagamentoService(
      EventoProcessadoRepository eventosProcessados,
      ReservaRepository reservas,
      AssentoRepository mapa,
      MeterRegistry metrics,
      Clock clock) {
    this.eventosProcessados = eventosProcessados;
    this.reservas = reservas;
    this.mapa = mapa;
    this.metrics = metrics;
    this.clock = clock;
  }

  /** What consuming one {@code order.paid} did. */
  public enum Resultado {
    /** The reservation was confirmed and its seats sold. */
    CONFIRMADA,
    /** The message had already been processed. */
    REPETIDA,
    /** The reservation was already confirmed; nothing to do. */
    JA_CONFIRMADA,
    /** The reservation was not open: nothing was sold and the conflict was recorded. */
    CONFLITO
  }

  /**
   * Confirms the reservation of an order paid at {@code pagoEm}. The reservation is locked first,
   * waiting for the expiration worker if it holds it, and then its seats, in the order of US-23 and
   * US-24. The batches do not change: the places left them when the reservation was made.
   */
  @Transactional
  public Resultado confirmar(
      String eventId, String origem, UUID pedidoId, UUID reservaId, Instant pagoEm) {
    Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    if (!eventosProcessados.registrarSeNovo(CONSUMIDOR, eventId, origem, now)) {
      LOG.debug("Ignoring repeated message {} from {}", eventId, origem);
      return Resultado.REPETIDA;
    }
    Optional<Reserva> found = reservas.lockById(reservaId);
    if (found.isEmpty()) {
      return conflict(pedidoId, reservaId, NAO_ENCONTRADA);
    }
    Reserva reserva = found.get();
    if (reserva.estado() == EstadoReserva.CONFIRMADA) {
      LOG.info("Reservation {} of order {} is already confirmed", reservaId, pedidoId);
      return Resultado.JA_CONFIRMADA;
    }
    if (!reserva.isOpen(pagoEm)) {
      String estado =
          reserva.estado() == EstadoReserva.ATIVA ? ATIVA_VENCIDA : reserva.estado().name();
      return conflict(pedidoId, reservaId, estado);
    }
    Reserva confirmada = reserva.confirmPaidAt(pagoEm);
    List<UUID> assentoIds =
        List.copyOf(
            confirmada.itens().stream()
                .map(ReservaItem::assentoId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(TreeSet::new)));
    if (!assentoIds.isEmpty()) {
      mapa.lockAssentos(assentoIds);
      mapa.changeAssentos(assentoIds, EstadoAssento.RESERVADO, EstadoAssento.VENDIDO);
    }
    reservas.confirm(confirmada);
    return Resultado.CONFIRMADA;
  }

  private Resultado conflict(UUID pedidoId, UUID reservaId, String estado) {
    LOG.warn(
        "Payment of order {} not applied: reservation {} is {}; nothing was sold again",
        pedidoId,
        reservaId,
        estado);
    Counter counter = Counter.builder(CONFLITO_METRIC).tag("estado", estado).register(metrics);
    // Counted once the message is done, so that a rolled back and retried attempt counts once.
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              counter.increment();
            }
          });
    } else {
      counter.increment();
    }
    return Resultado.CONFLITO;
  }
}
