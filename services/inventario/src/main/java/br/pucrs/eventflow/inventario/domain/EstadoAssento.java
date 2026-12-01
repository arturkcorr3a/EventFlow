package br.pucrs.eventflow.inventario.domain;

/** State of a seat; reservations and sales (US-23 to US-25) move it away from {@code LIVRE}. */
public enum EstadoAssento {
  LIVRE,
  RESERVADO,
  VENDIDO
}
