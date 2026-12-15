package br.pucrs.eventflow.checkout.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A purchase of the places of one reservation, with the copies of the customer and the event that
 * the Emissão needs (docs/modelo-dados-conceitual.md, section 6). Its state only changes through
 * {@link #aplicar}, the order state machine of US-27.
 */
public record Pedido(
    UUID id,
    UUID reservaId,
    DadosCliente cliente,
    DadosEvento evento,
    EstadoPedido estado,
    BigDecimal valorTotal,
    Instant expiraEm,
    int versao,
    Instant criadoEm,
    List<ItemPedido> itens) {

  /** Requires every field and at least one item. */
  public Pedido {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(reservaId, "reservaId");
    Objects.requireNonNull(cliente, "cliente");
    Objects.requireNonNull(evento, "evento");
    Objects.requireNonNull(estado, "estado");
    Objects.requireNonNull(valorTotal, "valorTotal");
    Objects.requireNonNull(expiraEm, "expiraEm");
    Objects.requireNonNull(criadoEm, "criadoEm");
    itens = List.copyOf(itens);
    if (itens.isEmpty()) {
      throw new IllegalArgumentException("an order needs at least one item");
    }
  }

  /**
   * A new order in CRIADO for the places of a reservation, created now. The total is the sum of the
   * unit prices and the deadline is the one of the reservation.
   */
  public static Pedido criar(
      UUID reservaId,
      DadosCliente cliente,
      DadosEvento evento,
      Instant expiraEm,
      List<ItemPedido> itens,
      Instant agora) {
    BigDecimal total =
        itens.stream().map(ItemPedido::precoUnitario).reduce(BigDecimal.ZERO, BigDecimal::add);
    return new Pedido(
        UUID.randomUUID(),
        reservaId,
        cliente,
        evento,
        EstadoPedido.CRIADO,
        total,
        expiraEm,
        0,
        agora,
        itens);
  }

  /** Whether the given user is the customer of the order. */
  public boolean isOwnedBy(UUID userId) {
    return cliente.id().equals(userId);
  }

  /**
   * Whether a payment may start at {@code agora}: the order is RESERVADO and more than {@code
   * margemInicio} is left before {@code expiraEm} (US-30, design D1.1).
   */
  public boolean prazoParaIniciarPagamento(Instant agora, Duration margemInicio) {
    return estado == EstadoPedido.RESERVADO && agora.isBefore(expiraEm.minus(margemInicio));
  }

  /** Applies a reason as {@link #aplicar(MotivoTransicao, Instant, Duration)} with no margin. */
  public ResultadoTransicao aplicar(MotivoTransicao motivo, Instant agora) {
    return aplicar(motivo, agora, Duration.ZERO);
  }

  /**
   * Applies a reason to the order at {@code agora} (design D1 of US-27). The transition is accepted
   * when the current state is one of the origins of the reason and its deadline holds; otherwise it
   * is rejected and the order stays as it is. Final states reject every reason. Deadlines: a
   * refused or failed payment only before {@code expiraEm}; an approved payment only until {@code
   * expiraEm} minus {@code margemConfirmacao} (US-30, design D1.2), so that the sale reaches the
   * Inventário before the reservation is released.
   */
  public ResultadoTransicao aplicar(
      MotivoTransicao motivo, Instant agora, Duration margemConfirmacao) {
    Objects.requireNonNull(motivo, "motivo");
    Objects.requireNonNull(agora, "agora");
    Objects.requireNonNull(margemConfirmacao, "margemConfirmacao");
    boolean aceita = isAllowed(motivo, agora, margemConfirmacao);
    TransicaoPedido transicao =
        new TransicaoPedido(UUID.randomUUID(), id, estado, motivo.destino(), aceita, motivo, agora);
    Pedido depois = aceita ? withEstado(motivo.destino()) : this;
    return new ResultadoTransicao(depois, transicao);
  }

  private boolean isAllowed(MotivoTransicao motivo, Instant agora, Duration margemConfirmacao) {
    if (estado.isFinal() || !motivo.permiteOrigem(estado)) {
      return false;
    }
    return switch (motivo) {
      // A refused or failed payment only gives the places back to the customer within the deadline.
      case PAGAMENTO_RECUSADO, PAGAMENTO_FALHOU -> agora.isBefore(expiraEm);
      case PAGAMENTO_APROVADO -> !agora.isAfter(expiraEm.minus(margemConfirmacao));
      default -> true;
    };
  }

  private Pedido withEstado(EstadoPedido novo) {
    return new Pedido(
        id, reservaId, cliente, evento, novo, valorTotal, expiraEm, versao, criadoEm, itens);
  }
}
