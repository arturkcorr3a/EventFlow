package br.pucrs.eventflow.inventario.application;

import java.time.Duration;
import java.util.Optional;

/**
 * Cache of the catalog reads. Failures surface as exceptions; the service treats them as misses.
 */
public interface CatalogoCache {

  /** The current version of the catalog; a new version makes every older entry unreachable. */
  long versao();

  /** The cached text of a key, if there is one. */
  Optional<String> ler(String chave);

  /** Stores a text under a key for the given time. */
  void gravar(String chave, String valor, Duration ttl);
}
