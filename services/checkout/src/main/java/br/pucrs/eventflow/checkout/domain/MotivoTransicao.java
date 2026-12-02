package br.pucrs.eventflow.checkout.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * Why an order changes state. Each reason has a single target state and the states it may start
 * from (US-27, design D1); any other combination is rejected.
 */
public enum MotivoTransicao {
  /** The Inventário confirmed that the reservation is active and belongs to the customer. */
  RESERVA_CONFIRMADA(EstadoPedido.RESERVADO, EnumSet.of(EstadoPedido.CRIADO)),
  /** The customer started paying (US-30). */
  PAGAMENTO_INICIADO(EstadoPedido.AGUARDANDO, EnumSet.of(EstadoPedido.RESERVADO)),
  /** The payment gateway approved the payment (US-30). */
  PAGAMENTO_APROVADO(EstadoPedido.PAGO, EnumSet.of(EstadoPedido.AGUARDANDO)),
  /** The payment gateway refused the payment; only within the deadline (US-30). */
  PAGAMENTO_RECUSADO(EstadoPedido.RESERVADO, EnumSet.of(EstadoPedido.AGUARDANDO)),
  /**
   * The payment gateway failed (error answer or unreachable), so nothing was charged and the
   * customer may try again; only within the deadline (US-30, design D8).
   */
  PAGAMENTO_FALHOU(EstadoPedido.RESERVADO, EnumSet.of(EstadoPedido.AGUARDANDO)),
  /** The reservation expired in the Inventário before the order was paid (US-32). */
  RESERVA_EXPIRADA(
      EstadoPedido.EXPIRADO, EnumSet.of(EstadoPedido.RESERVADO, EstadoPedido.AGUARDANDO)),
  /**
   * The customer cancelled the reservation in the Inventário before the order was paid (US-32). The
   * order expires too: there is no CANCELADO state, the reason tells the two apart.
   */
  RESERVA_CANCELADA(
      EstadoPedido.EXPIRADO, EnumSet.of(EstadoPedido.RESERVADO, EstadoPedido.AGUARDANDO));

  private final EstadoPedido destino;
  private final Set<EstadoPedido> origens;

  MotivoTransicao(EstadoPedido destino, Set<EstadoPedido> origens) {
    this.destino = destino;
    this.origens = origens;
  }

  /** The state the order goes to when the transition is accepted. */
  public EstadoPedido destino() {
    return destino;
  }

  /** Whether an order in {@code origem} may take this transition. */
  public boolean permiteOrigem(EstadoPedido origem) {
    return origens.contains(origem);
  }
}
