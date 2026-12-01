package br.pucrs.eventflow.inventario.domain;

import java.util.List;

/** The new map would remove seats that are reserved or sold. */
public class AssentoEmUsoException extends RuntimeException {

  private final List<String> assentos;

  /** Creates the exception for the labels ({@code Setor/Fila-numero}) of the seats in use. */
  public AssentoEmUsoException(List<String> assentos) {
    super(assentos.size() + " seat(s) reserved or sold would be removed");
    this.assentos = List.copyOf(assentos);
  }

  /** Labels of the seats in use that would be removed. */
  public List<String> assentos() {
    return assentos;
  }
}
