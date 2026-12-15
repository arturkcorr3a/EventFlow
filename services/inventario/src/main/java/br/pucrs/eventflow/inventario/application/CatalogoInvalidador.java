package br.pucrs.eventflow.inventario.application;

/**
 * Tells the catalog cache that something it shows has changed. Called inside the transaction of the
 * change; the invalidation takes effect after the commit, and a rollback cancels it. The
 * reservation stories call this too whenever availability changes.
 */
public interface CatalogoInvalidador {

  /** Makes every cached catalog entry stale. */
  void invalidar();
}
