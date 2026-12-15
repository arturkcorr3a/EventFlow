package br.pucrs.eventflow.checkout.config;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Exposes the number of pending rows in the {@code outbox} table as the Prometheus gauge {@code
 * eventflow_outbox_pending} (US-44.1). Returns 0 while the table has not been migrated yet.
 */
@Configuration(proxyBeanMethods = false)
class OutboxMetrics {

  private static final String COUNT_PENDING_SQL =
      "SELECT COUNT(*) FROM outbox WHERE publicado_em IS NULL";

  OutboxMetrics(MeterRegistry registry, JdbcClient jdbc) {
    Gauge.builder("eventflow_outbox_pending", () -> countPending(jdbc))
        .description("Number of unpublished rows waiting in the transactional outbox")
        .register(registry);
  }

  private static double countPending(JdbcClient jdbc) {
    try {
      Long count = jdbc.sql(COUNT_PENDING_SQL).query(Long.class).single();
      return count == null ? 0.0 : count.doubleValue();
    } catch (DataAccessException ex) {
      return 0.0;
    }
  }
}
