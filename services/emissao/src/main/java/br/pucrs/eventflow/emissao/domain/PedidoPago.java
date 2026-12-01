package br.pucrs.eventflow.emissao.domain;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The paid order of an {@code order.paid} message (docs/estrutura-mensageria-kafka.md, section
 * 5.4), with the copies of the event and of the holder the tickets need (US-34).
 */
public record PedidoPago(
    UUID pedidoId,
    UUID eventoId,
    String eventoNome,
    Instant eventoDataHora,
    String eventoLocal,
    UUID clienteId,
    String clienteNome,
    String clienteEmail,
    List<ItemPedidoPago> itens) {

  /**
   * Validates the contract of the message.
   *
   * @throws MensagemInvalidaException when a required field is missing or blank, the order has no
   *     item, or an item or a seat repeats
   */
  public PedidoPago {
    require(pedidoId, "pedidoId");
    require(eventoId, "eventoId");
    require(eventoDataHora, "eventoDataHora");
    require(clienteId, "clienteId");
    eventoNome = text(eventoNome, "eventoNome");
    eventoLocal = text(eventoLocal, "eventoLocal");
    clienteNome = text(clienteNome, "clienteNome");
    clienteEmail = text(clienteEmail, "clienteEmail");
    if (itens == null || itens.isEmpty()) {
      throw new MensagemInvalidaException("order.paid has no itens");
    }
    if (itens.stream().anyMatch(Objects::isNull)) {
      throw new MensagemInvalidaException("order.paid has a null item");
    }
    Set<UUID> items = new HashSet<>();
    Set<UUID> seats = new HashSet<>();
    for (ItemPedidoPago item : itens) {
      if (!items.add(item.itemPedidoId())) {
        throw new MensagemInvalidaException("repeated itemPedidoId " + item.itemPedidoId());
      }
      if (item.assentoId() != null && !seats.add(item.assentoId())) {
        throw new MensagemInvalidaException("repeated assentoId " + item.assentoId());
      }
    }
    itens = List.copyOf(itens);
  }

  /**
   * What is printed on the ticket of {@code item}: the copies of this order and of the item, with
   * the ticket's id, code and instant of issue.
   */
  public DadosIngresso dadosIngresso(
      ItemPedidoPago item, UUID ingressoId, String codigo, Instant emitidoEm) {
    return new DadosIngresso(
        ingressoId,
        codigo,
        eventoId,
        eventoNome,
        eventoDataHora,
        eventoLocal,
        item.setorNome(),
        item.assentoRotulo(),
        clienteNome,
        emitidoEm);
  }

  static void require(Object value, String name) {
    if (value == null) {
      throw new MensagemInvalidaException("order.paid has no " + name);
    }
  }

  static String text(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new MensagemInvalidaException("order.paid has no " + name);
    }
    return value.strip();
  }
}
