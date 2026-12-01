package br.pucrs.eventflow.iam.application;

import java.util.List;

/**
 * A page of results, in the format the other services of the platform use.
 *
 * @param itens the results of this page
 * @param total number of results across all pages
 * @param page index of this page, from 0
 * @param size maximum number of results per page
 * @param totalPages number of pages
 */
public record Pagina<T>(List<T> itens, long total, int page, int size, int totalPages) {

  /** A page with the number of pages derived from the total and the size. */
  public static <T> Pagina<T> of(List<T> itens, long total, int page, int size) {
    return new Pagina<>(List.copyOf(itens), total, page, size, (int) ((total + size - 1) / size));
  }
}
