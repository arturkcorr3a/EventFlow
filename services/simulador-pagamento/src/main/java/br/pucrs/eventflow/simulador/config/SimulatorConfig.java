package br.pucrs.eventflow.simulador.config;

import br.pucrs.eventflow.simulador.application.CobrancaAceita;
import br.pucrs.eventflow.simulador.application.CobrancaRepository;
import br.pucrs.eventflow.simulador.application.CobrancaService;
import br.pucrs.eventflow.simulador.application.ConfiguracaoService;
import br.pucrs.eventflow.simulador.application.EstornoConcluido;
import br.pucrs.eventflow.simulador.application.EstornoService;
import br.pucrs.eventflow.simulador.application.IdempotencyStore;
import br.pucrs.eventflow.simulador.application.WebhookDeliveryService;
import br.pucrs.eventflow.simulador.application.WebhookSender;
import br.pucrs.eventflow.simulador.application.WebhookSettings;
import br.pucrs.eventflow.simulador.domain.ConfiguracaoSimulador;
import br.pucrs.eventflow.simulador.messaging.WebhookSigner;
import br.pucrs.eventflow.simulador.persistence.InMemoryIdempotencyStore;
import java.net.http.HttpClient;
import java.time.Clock;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wiring of the use cases with the in-memory state, the scheduler and the HTTP client. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SimulatorProperties.class)
class SimulatorConfig {

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  /** Validated at startup: an invalid {@code SIMULATOR_*} value stops the service. */
  @Bean
  ConfiguracaoService configuracaoService(SimulatorProperties properties) {
    return new ConfiguracaoService(
        new ConfiguracaoSimulador(
            properties.mode(), properties.responseDelay(), properties.webhookDelay()));
  }

  @Bean
  WebhookSettings webhookSettings(SimulatorProperties properties) {
    return new WebhookSettings(
        properties.webhookTimeout(),
        properties.webhookRetryInterval(),
        properties.webhookMaxAttempts());
  }

  /**
   * Signer of the webhook (US-30, design D5). Validated at startup: without {@code
   * PAGAMENTO_WEBHOOK_SECRET}, or with fewer than 32 bytes, the service does not start. Read with
   * {@code @Value} rather than kept in {@link SimulatorProperties}, so that it is never part of a
   * printed record.
   */
  @Bean
  WebhookSigner webhookSigner(@Value("${simulator.webhook-secret:}") String secret) {
    return new WebhookSigner(secret);
  }

  /** Idempotency keys of the charge creation. */
  @Bean
  IdempotencyStore<CobrancaAceita> cobrancaIdempotency() {
    return new InMemoryIdempotencyStore<>();
  }

  /** Idempotency keys of the refunds, independent from those of the creation (US-30). */
  @Bean
  IdempotencyStore<EstornoConcluido> estornoIdempotency() {
    return new InMemoryIdempotencyStore<>();
  }

  @Bean
  EstornoService estornoService(
      CobrancaRepository cobrancas,
      IdempotencyStore<EstornoConcluido> estornoIdempotency,
      Clock clock) {
    return new EstornoService(cobrancas, estornoIdempotency, clock);
  }

  @Bean
  HttpClient webhookHttpClient(WebhookSettings settings) {
    return HttpClient.newBuilder()
        .connectTimeout(settings.timeout())
        .followRedirects(HttpClient.Redirect.NEVER)
        .build();
  }

  /** Timer of the webhook deliveries; the deliveries themselves run on virtual threads. */
  @Bean(destroyMethod = "shutdownNow")
  ScheduledExecutorService webhookScheduler() {
    return Executors.newSingleThreadScheduledExecutor(
        Thread.ofPlatform().name("webhook-scheduler").daemon().factory());
  }

  @Bean
  WebhookDeliveryService webhookDeliveryService(
      WebhookSender sender,
      ScheduledExecutorService webhookScheduler,
      WebhookSettings settings,
      Clock clock) {
    return new WebhookDeliveryService(sender, webhookScheduler, settings, clock);
  }

  @Bean
  CobrancaService cobrancaService(
      CobrancaRepository cobrancas,
      IdempotencyStore<CobrancaAceita> idempotency,
      ConfiguracaoService configuracao,
      WebhookDeliveryService webhooks,
      Clock clock) {
    return new CobrancaService(cobrancas, idempotency, configuracao, webhooks, clock);
  }
}
