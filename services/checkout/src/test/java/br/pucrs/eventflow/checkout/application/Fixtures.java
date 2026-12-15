package br.pucrs.eventflow.checkout.application;

import br.pucrs.eventflow.checkout.domain.DadosCliente;
import br.pucrs.eventflow.checkout.domain.DadosEvento;
import br.pucrs.eventflow.checkout.domain.EstadoPedido;
import br.pucrs.eventflow.checkout.domain.ItemPedido;
import br.pucrs.eventflow.checkout.domain.Pedido;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Orders for the tests of the application layer. */
final class Fixtures {

  static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  static final UUID CLIENTE = UUID.randomUUID();

  private Fixtures() {}

  static DadosCliente cliente() {
    return new DadosCliente(CLIENTE, "Maria Silva", "maria@example.com");
  }

  static DadosEvento evento() {
    return new DadosEvento(
        UUID.randomUUID(),
        "Festival de Verão",
        Instant.parse("2027-01-15T22:00:00Z"),
        "Arena Porto Alegre");
  }

  /** An order in the given state with a numbered seat and a standing place. */
  static Pedido pedido(EstadoPedido estado) {
    Pedido criado =
        Pedido.criar(
            UUID.randomUUID(),
            cliente(),
            evento(),
            NOW.plusSeconds(600),
            List.of(
                ItemPedido.of(
                    UUID.randomUUID(),
                    "Cadeira Inferior",
                    UUID.randomUUID(),
                    null,
                    new BigDecimal("250.00")),
                ItemPedido.of(UUID.randomUUID(), "Pista", null, null, new BigDecimal("120.00"))),
            NOW);
    return new Pedido(
        criado.id(),
        criado.reservaId(),
        criado.cliente(),
        criado.evento(),
        estado,
        criado.valorTotal(),
        criado.expiraEm(),
        2,
        criado.criadoEm(),
        criado.itens());
  }
}
