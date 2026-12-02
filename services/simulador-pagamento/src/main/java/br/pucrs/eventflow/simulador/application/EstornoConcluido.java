package br.pucrs.eventflow.simulador.application;

import br.pucrs.eventflow.simulador.domain.EstadoCobranca;
import java.time.Instant;
import java.util.UUID;

/**
 * Answer to a refund, kept under its {@code Idempotency-Key} so a repeated request gets the same
 * answer (US-30).
 *
 * @param transacaoId the refunded charge
 * @param estado always {@link EstadoCobranca#ESTORNADO}
 * @param estornadaEm instant of the refund
 */
public record EstornoConcluido(UUID transacaoId, EstadoCobranca estado, Instant estornadaEm) {}
