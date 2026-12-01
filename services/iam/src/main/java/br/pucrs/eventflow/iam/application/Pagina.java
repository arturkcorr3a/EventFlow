package br.pucrs.eventflow.iam.application;

import java.util.List;

/** One page of a result, with the total of items across all pages; {@code page} is 0-based. */
public record Pagina<T>(List<T> itens, long total, int page, int size) {

  /** Number of pages needed to show all the items. */
  public int totalPages() {
    return (int) ((total + size - 1) / size);
  }
}
