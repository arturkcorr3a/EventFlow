package br.pucrs.eventflow.inventario.application;

import java.time.Instant;

/** Filters of the public catalog; any of them may be null. */
public record FiltroCatalogo(String q, String cidade, String categoria, Instant de, Instant ate) {

  /** Canonical text of the filters, the basis of the cache key. */
  String canonico() {
    return String.join(
        "|",
        normalizar(q),
        normalizar(cidade),
        normalizar(categoria),
        de == null ? "" : de.toString(),
        ate == null ? "" : ate.toString());
  }

  private static String normalizar(String texto) {
    return texto == null ? "" : texto.trim().toLowerCase(java.util.Locale.ROOT);
  }
}
