package br.pucrs.eventflow.iam.api;

import br.pucrs.eventflow.iam.application.Pagina;
import java.util.List;
import java.util.function.Function;

/** A page of results: {@code page} is 0-based (same shape as in the Inventário). */
record PaginaResponse<T>(List<T> itens, long total, int page, int size, int totalPages) {

  static <E, T> PaginaResponse<T> de(Pagina<E> pagina, Function<E, T> mapper) {
    return new PaginaResponse<>(
        pagina.itens().stream().map(mapper).toList(),
        pagina.total(),
        pagina.page(),
        pagina.size(),
        pagina.totalPages());
  }
}
