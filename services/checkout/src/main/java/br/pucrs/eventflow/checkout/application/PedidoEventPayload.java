package br.pucrs.eventflow.checkout.application;

import br.pucrs.eventflow.checkout.domain.EstadoPedido;
import br.pucrs.eventflow.checkout.domain.ItemPedido;
import br.pucrs.eventflow.checkout.domain.Pedido;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Outbox message of an accepted order transition: {@code order.paid} (section 5.4 of
 * docs/estrutura-mensageria-kafka.md) when the order reaches PAGO, {@code order.status-changed}
 * (section 5.3) otherwise (US-27, design D5). Built like the payloads of the Inventário:
 * identifiers and instants as ISO 8601 text, money as decimal numbers.
 */
public final class PedidoEventPayload {

  /** Type of the aggregate in the outbox; the publisher of US-31 maps it to checkout.pedidos. */
  public static final String AGREGADO_TIPO = "PEDIDO";

  /** Event type of every accepted transition except the one to PAGO. */
  public static final String ORDER_STATUS_CHANGED = "order.status-changed";

  /** Event type of the transition to PAGO. */
  public static final String ORDER_PAID = "order.paid";

  private PedidoEventPayload() {}

  /** The outbox message of an accepted transition, describing the order after it. */
  public static NovaMensagem message(Pedido pedido, TransicaoPedido transicao) {
    if (!transicao.aceita()) {
      throw new IllegalArgumentException("a rejected transition publishes no event");
    }
    if (transicao.destino() == EstadoPedido.PAGO) {
      return new NovaMensagem(AGREGADO_TIPO, pedido.id(), ORDER_PAID, paid(pedido, transicao));
    }
    return new NovaMensagem(
        AGREGADO_TIPO, pedido.id(), ORDER_STATUS_CHANGED, statusChanged(pedido, transicao));
  }

  static Map<String, Object> statusChanged(Pedido pedido, TransicaoPedido transicao) {
    Map<String, Object> payload = ids(pedido);
    payload.put("estadoOrigem", transicao.origem().name());
    payload.put("estadoDestino", transicao.destino().name());
    payload.put("motivo", transicao.motivo().name());
    return payload;
  }

  static Map<String, Object> paid(Pedido pedido, TransicaoPedido transicao) {
    Map<String, Object> payload = ids(pedido);
    payload.put("eventoNome", pedido.evento().nome());
    payload.put("eventoDataHora", pedido.evento().dataHora().toString());
    payload.put("eventoLocal", pedido.evento().local());
    payload.put("clienteNome", pedido.cliente().nome());
    payload.put("clienteEmail", pedido.cliente().email());
    payload.put("valorTotal", pedido.valorTotal());
    payload.put("pagoEm", transicao.ocorridoEm().toString());
    List<Map<String, Object>> itens =
        pedido.itens().stream().map(PedidoEventPayload::item).toList();
    payload.put("itens", itens);
    return payload;
  }

  private static Map<String, Object> ids(Pedido pedido) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("pedidoId", pedido.id().toString());
    payload.put("reservaId", pedido.reservaId().toString());
    payload.put("eventoId", pedido.evento().id().toString());
    payload.put("clienteId", pedido.cliente().id().toString());
    return payload;
  }

  private static Map<String, Object> item(ItemPedido item) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("itemPedidoId", item.id().toString());
    m.put("setorId", item.setorId().toString());
    m.put("setorNome", item.setorNome());
    m.put("assentoId", text(item.assentoId()));
    m.put("assentoRotulo", item.assentoRotulo());
    m.put("precoUnitario", item.precoUnitario());
    return m;
  }

  private static String text(UUID id) {
    return id == null ? null : id.toString();
  }
}
