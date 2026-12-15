package br.pucrs.eventflow.telemetria.application;

import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import br.pucrs.eventflow.telemetria.domain.EventoPublicado;
import br.pucrs.eventflow.telemetria.domain.EventoReserva;
import br.pucrs.eventflow.telemetria.domain.IngressosEmitidos;
import br.pucrs.eventflow.telemetria.domain.PedidoPago;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional, idempotent ingestion of navigation and domain events (US-41.3). Each method
 * records {@code evento_processado} and applies the domain effect in a single ACID transaction.
 */
@Service
public class IngestaoEventosService {

  public static final String CONSUMIDOR = "telemetria";

  private final EventoProcessadoRepository eventosProcessados;
  private final TelemetriaIngestaoRepository repositorio;
  private final List<ManipuladorEventoDominio> manipuladores;
  private final Clock clock;

  /** Creates the idempotent event ingestion service. */
  public IngestaoEventosService(
      EventoProcessadoRepository eventosProcessados,
      TelemetriaIngestaoRepository repositorio,
      List<ManipuladorEventoDominio> manipuladores,
      Clock clock) {
    this.eventosProcessados = eventosProcessados;
    this.repositorio = repositorio;
    this.manipuladores = List.copyOf(manipuladores);
    this.clock = clock;
  }

  /** Persists a navigation event once per {@code eventId}. */
  @Transactional
  public boolean ingerirNavegacao(String eventId, String origem, EventoNavegacao evento) {
    if (!registrar(eventId, origem)) {
      return false;
    }
    repositorio.salvarNavegacao(evento);
    manipuladores.forEach(m -> m.aoRegistrarNavegacao(evento));
    return true;
  }

  /** Upserts event and sector projections once per {@code eventId}. */
  @Transactional
  public boolean ingerirEventoPublicado(String eventId, String origem, EventoPublicado evento) {
    if (!registrar(eventId, origem)) {
      return false;
    }
    repositorio.salvarEventoReferencia(evento);
    manipuladores.forEach(m -> m.aoPublicarEvento(evento));
    return true;
  }

  /** Ingests a reservation lifecycle event once per {@code eventId}. */
  @Transactional
  public boolean ingerirReserva(String eventId, String origem, EventoReserva evento) {
    if (!registrar(eventId, origem)) {
      return false;
    }
    manipuladores.forEach(m -> m.aoAlterarReserva(evento));
    return true;
  }

  /** Ingests an {@code order.paid} event once per {@code eventId}. */
  @Transactional
  public boolean ingerirPedidoPago(String eventId, String origem, PedidoPago evento) {
    if (!registrar(eventId, origem)) {
      return false;
    }
    manipuladores.forEach(m -> m.aoPagarPedido(evento));
    return true;
  }

  /** Ingests a {@code ticket.issued} event once per {@code eventId}. */
  @Transactional
  public boolean ingerirIngressosEmitidos(String eventId, String origem, IngressosEmitidos evento) {
    if (!registrar(eventId, origem)) {
      return false;
    }
    manipuladores.forEach(m -> m.aoEmitirIngressos(evento));
    return true;
  }

  private boolean registrar(String eventId, String origem) {
    return eventosProcessados.registrarSeNovo(CONSUMIDOR, eventId, origem, clock.instant());
  }
}
