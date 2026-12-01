package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.application.Pagina;
import java.util.List;
import java.util.function.Function;

/** A page of results: {@code page} is 0-based. */
record PaginaResponse<T>(List<T> itens, long total, int page, int size, int totalPages) {

  static <E, T> PaginaResponse<T> de(Pagina<E> pagina, Function<E, T> mapa) {
    return new PaginaResponse<>(
        pagina.itens().stream().map(mapa).toList(),
        pagina.total(),
        pagina.pagina(),
        pagina.tamanho(),
        pagina.totalPaginas());
  }
}
