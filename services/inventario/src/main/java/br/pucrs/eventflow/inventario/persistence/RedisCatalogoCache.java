package br.pucrs.eventflow.inventario.persistence;

import br.pucrs.eventflow.inventario.application.CatalogoCache;
import br.pucrs.eventflow.inventario.application.CatalogoInvalidador;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The catalog cache in Redis. Invalidation is a single counter: bumping the version makes every
 * older key unreachable in O(1) (they expire by TTL). It runs after the commit of the changing
 * transaction, so a rollback invalidates nothing and no reader repopulates the cache with data that
 * is about to change.
 */
@Component
class RedisCatalogoCache implements CatalogoCache, CatalogoInvalidador {

  static final String CHAVE_VERSAO = "inventario:catalogo:versao";

  private static final Logger LOG = LoggerFactory.getLogger(RedisCatalogoCache.class);

  private final StringRedisTemplate redis;

  RedisCatalogoCache(StringRedisTemplate redis) {
    this.redis = redis;
  }

  @Override
  public long versao() {
    String valor = redis.opsForValue().get(CHAVE_VERSAO);
    return valor == null ? 0 : Long.parseLong(valor);
  }

  @Override
  public Optional<String> ler(String chave) {
    return Optional.ofNullable(redis.opsForValue().get(chave));
  }

  @Override
  public void gravar(String chave, String valor, Duration ttl) {
    redis.opsForValue().set(chave, valor, ttl);
  }

  @Override
  public void invalidar() {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              incrementar();
            }
          });
    } else {
      incrementar();
    }
  }

  private void incrementar() {
    try {
      redis.opsForValue().increment(CHAVE_VERSAO);
    } catch (RuntimeException e) {
      // The entries still expire by TTL; the write that caused this has already committed.
      LOG.warn("Could not invalidate the catalog cache: {}", e.toString());
    }
  }
}
