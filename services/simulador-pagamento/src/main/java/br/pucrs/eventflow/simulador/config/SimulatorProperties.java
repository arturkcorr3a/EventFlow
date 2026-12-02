package br.pucrs.eventflow.simulador.config;

import br.pucrs.eventflow.simulador.domain.ModoSimulacao;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Initial behavior of the simulator ({@code simulator.*}, from the {@code SIMULATOR_*} environment
 * variables in {@code application.yaml}).
 *
 * @param mode initial mode
 * @param responseDelay initial delay of the delay scenario
 * @param webhookDelay initial delay of the first webhook delivery
 * @param webhookTimeout time limit of one webhook delivery
 * @param webhookRetryInterval interval between automatic webhook attempts
 * @param webhookMaxAttempts maximum number of automatic webhook attempts
 */
@ConfigurationProperties("simulator")
public record SimulatorProperties(
    ModoSimulacao mode,
    Duration responseDelay,
    Duration webhookDelay,
    Duration webhookTimeout,
    Duration webhookRetryInterval,
    int webhookMaxAttempts) {}
