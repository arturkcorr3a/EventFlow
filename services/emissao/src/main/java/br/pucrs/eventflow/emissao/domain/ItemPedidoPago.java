package br.pucrs.eventflow.emissao.domain;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One item of a paid order, which is one place (docs/estrutura-mensageria-kafka.md, section 5.4). A
 * standing place has neither {@code assentoId} nor {@code assentoRotulo}. The unit price is kept
 * with the ticket for the receipt of US-36.
 */
public record ItemPedidoPago(
    UUID itemPedidoId,
    UUID setorId,
    String setorNome,
    UUID assentoId,
    String assentoRotulo,
    BigDecimal precoUnitario) {

  /**
   * Validates the contract of the item.
   *
   * @throws MensagemInvalidaException when a required field is missing, the price is negative, or
   *     the seat has an id without a label or a label without an id
   */
  public ItemPedidoPago {
    PedidoPago.require(itemPedidoId, "itemPedidoId");
    PedidoPago.require(setorId, "setorId");
    setorNome = PedidoPago.text(setorNome, "setorNome");
    boolean hasLabel = assentoRotulo != null && !assentoRotulo.isBlank();
    if ((assentoId == null) == hasLabel) {
      throw new MensagemInvalidaException(
          "item " + itemPedidoId + " must have both assentoId and assentoRotulo, or neither");
    }
    assentoRotulo = hasLabel ? assentoRotulo.strip() : null;
    precoUnitario = PedidoPago.money(precoUnitario, "precoUnitario");
  }
}
