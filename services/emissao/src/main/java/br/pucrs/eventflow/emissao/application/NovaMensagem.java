package br.pucrs.eventflow.emissao.application;

import java.util.Map;
import java.util.UUID;

/** A domain event to be written to the outbox together with the change that caused it. */
public record NovaMensagem(
    String agregadoTipo, UUID agregadoId, String tipoEvento, Map<String, Object> payload) {}
