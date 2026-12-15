package br.pucrs.eventflow.inventario.application;

import java.util.List;

/** One page of a result, with the total of items across all pages. */
public record Pagina<T>(List<T> itens, long total, int pagina, int tamanho) {

  /** Number of pages needed to show all the items. */
  public int totalPaginas() {
    return (int) ((total + tamanho - 1) / tamanho);
  }
}
