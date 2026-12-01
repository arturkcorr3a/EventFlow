package br.pucrs.eventflow.inventario.application;

import java.time.Instant;
import java.util.UUID;

/** A row of the outbox waiting to be published. */
public record MensagemOutbox(
    UUID id,
    long sequencia,
    String agregadoTipo,
    UUID agregadoId,
    String tipoEvento,
    String payload,
    Instant criadoEm) {}
