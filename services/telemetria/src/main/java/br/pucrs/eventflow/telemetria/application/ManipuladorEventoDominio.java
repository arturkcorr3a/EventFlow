package br.pucrs.eventflow.telemetria.application;

import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import br.pucrs.eventflow.telemetria.domain.EventoPublicado;
import br.pucrs.eventflow.telemetria.domain.EventoReserva;
import br.pucrs.eventflow.telemetria.domain.IngressosEmitidos;
import br.pucrs.eventflow.telemetria.domain.PedidoPago;

/**
 * Extension point invoked inside the ACID ingestion transaction after deduplication. US-42 attaches
 * the continuous metric window aggregator here.
 */
public interface ManipuladorEventoDominio {

  /** Invoked when a new navigation event is ingested. */
  default void aoRegistrarNavegacao(EventoNavegacao evento) {}

  /** Invoked when a new {@code event.published} event is ingested. */
  default void aoPublicarEvento(EventoPublicado evento) {}

  /** Invoked when a new {@code reservation.*} event is ingested. */
  default void aoAlterarReserva(EventoReserva evento) {}

  /** Invoked when a new {@code order.paid} event is ingested. */
  default void aoPagarPedido(PedidoPago evento) {}

  /** Invoked when a new {@code ticket.issued} event is ingested. */
  default void aoEmitirIngressos(IngressosEmitidos evento) {}
}
