package br.pucrs.eventflow.checkout.domain;

/** State of an order (US-27). PAGO and EXPIRADO are final. */
public enum EstadoPedido {
  CRIADO,
  RESERVADO,
  AGUARDANDO,
  PAGO,
  EXPIRADO;

  /** Whether an order in this state can no longer change state. */
  public boolean isFinal() {
    return this == PAGO || this == EXPIRADO;
  }
}
