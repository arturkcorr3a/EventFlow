package br.pucrs.eventflow.checkout.persistence;

import br.pucrs.eventflow.checkout.application.OutboxRelayLock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The relay lock as a PostgreSQL transaction-level advisory lock on {@code checkout_db}. */
@Repository
class JdbcOutboxRelayLock implements OutboxRelayLock {

  private final JdbcClient jdbc;

  JdbcOutboxRelayLock(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean tryAcquire() {
    return Boolean.TRUE.equals(
        jdbc.sql("SELECT pg_try_advisory_xact_lock(hashtext('checkout.outbox-relay'))")
            .query(Boolean.class)
            .single());
  }
}
