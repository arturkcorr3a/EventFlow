package br.pucrs.eventflow.emissao.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * An issued ticket ({@code INGRESSO} in docs/modelo-dados-conceitual.md, section 7): one place of a
 * paid order, with the copies printed on it and its document (US-34 and US-35).
 */
public record Ingresso(
    UUID id,
    UUID pedidoId,
    UUID itemPedidoId,
    UUID eventoId,
    UUID setorId,
    UUID assentoId,
    UUID clienteId,
    String codigo,
    String eventoNome,
    Instant eventoDataHora,
    String eventoLocal,
    String setorNome,
    String assentoRotulo,
    String titularNome,
    BigDecimal precoUnitario,
    String qrToken,
    String pdfRef,
    EstadoIngresso estado,
    Instant emitidoEm) {

  /** Requires every field but the seat. */
  public Ingresso {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(pedidoId, "pedidoId");
    Objects.requireNonNull(itemPedidoId, "itemPedidoId");
    Objects.requireNonNull(eventoId, "eventoId");
    Objects.requireNonNull(setorId, "setorId");
    Objects.requireNonNull(clienteId, "clienteId");
    Objects.requireNonNull(codigo, "codigo");
    Objects.requireNonNull(precoUnitario, "precoUnitario");
    Objects.requireNonNull(qrToken, "qrToken");
    Objects.requireNonNull(pdfRef, "pdfRef");
    Objects.requireNonNull(estado, "estado");
    Objects.requireNonNull(emitidoEm, "emitidoEm");
  }

  /** The ticket of {@code item}, just issued with the document of {@code dados}. */
  public static Ingresso emitido(
      PedidoPago pedido, ItemPedidoPago item, DadosIngresso dados, DocumentoIngresso documento) {
    return new Ingresso(
        dados.ingressoId(),
        pedido.pedidoId(),
        item.itemPedidoId(),
        pedido.eventoId(),
        item.setorId(),
        item.assentoId(),
        pedido.clienteId(),
        dados.codigo(),
        dados.eventoNome(),
        dados.eventoDataHora(),
        dados.eventoLocal(),
        dados.setorNome(),
        dados.assentoRotulo(),
        dados.titularNome(),
        item.precoUnitario(),
        documento.qrToken(),
        documento.pdfRef(),
        EstadoIngresso.EMITIDO,
        dados.emitidoEm());
  }
}
