package br.pucrs.eventflow.inventario.domain;

import java.util.UUID;

/** Summary of an event sector, as carried by the {@code event.published} message. */
public record SetorResumo(UUID setorId, String nome, String tipo, int capacidade) {}
