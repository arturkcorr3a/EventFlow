package br.pucrs.eventflow.telemetria.domain;

import java.util.List;
import java.util.UUID;

/** Validated batch of navigation events submitted by a browser session. */
public record LoteNavegacao(String sessaoId, UUID clienteId, List<ItemNavegacao> itens) {

  public static final int MAX_SESSAO_ID_LENGTH = 128;
  public static final int MAX_BATCH_SIZE = 50;

  /** Validates the session id and batch size limits. */
  public LoteNavegacao {
    if (sessaoId == null || sessaoId.isBlank()) {
      throw new TelemetriaInvalidaException("sessaoId is required");
    }
    sessaoId = sessaoId.trim();
    if (sessaoId.length() > MAX_SESSAO_ID_LENGTH) {
      throw new TelemetriaInvalidaException(
          "sessaoId must not exceed " + MAX_SESSAO_ID_LENGTH + " characters");
    }
    if (itens == null || itens.isEmpty()) {
      throw new TelemetriaInvalidaException("eventos must contain at least one item");
    }
    if (itens.size() > MAX_BATCH_SIZE) {
      throw new TelemetriaInvalidaException("eventos must not exceed " + MAX_BATCH_SIZE + " items");
    }
    for (ItemNavegacao item : itens) {
      if (item == null) {
        throw new TelemetriaInvalidaException("eventos must not contain null items");
      }
    }
    itens = List.copyOf(itens);
  }
}
