package br.pucrs.eventflow.emissao.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Contract of order.paid (US-34): what makes a paid order valid, and the tickets built from it. */
class PedidoPagoTest {

  static final UUID PEDIDO = UUID.fromString("0b9d5e2c-7a14-4f3e-8c61-5d2e9a4b7c30");
  static final UUID EVENTO = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
  static final UUID CLIENTE = UUID.fromString("5c6d7e8f-9a0b-4c1d-8e2f-3a4b5c6d7e8f");
  static final Instant EVENTO_DATA = Instant.parse("2027-01-15T22:00:00Z");
  static final BigDecimal PRECO = new BigDecimal("250.00");

  static ItemPedidoPago numerado() {
    return new ItemPedidoPago(
        UUID.randomUUID(),
        UUID.randomUUID(),
        "Cadeira Inferior",
        UUID.randomUUID(),
        "Fila C, 12",
        PRECO);
  }

  static ItemPedidoPago pista() {
    return new ItemPedidoPago(
        UUID.randomUUID(), UUID.randomUUID(), "Pista", null, null, new BigDecimal("90"));
  }

  static PedidoPago pedido(List<ItemPedidoPago> itens) {
    return pedido(new BigDecimal("340.00"), itens);
  }

  static PedidoPago pedido(BigDecimal valorTotal, List<ItemPedidoPago> itens) {
    return new PedidoPago(
        PEDIDO,
        EVENTO,
        "Festival de Verão",
        EVENTO_DATA,
        "Arena Porto Alegre",
        CLIENTE,
        "Maria Silva",
        "maria@example.com",
        valorTotal,
        itens);
  }

  @Test
  void orderWithSeatAndStandingPlace() {
    PedidoPago pedido = pedido(List.of(numerado(), pista()));

    assertThat(pedido.itens()).hasSize(2);
    assertThat(pedido.itens().get(1).assentoRotulo()).isNull();
  }

  @Test
  void valuesKeepTwoDecimalPlaces() {
    PedidoPago pedido = pedido(new BigDecimal("340"), List.of(numerado(), pista()));

    assertThat(pedido.valorTotal()).isEqualTo(new BigDecimal("340.00"));
    assertThat(pedido.itens().get(1).precoUnitario()).isEqualTo(new BigDecimal("90.00"));
  }

  @Test
  void freeTicketIsAccepted() {
    ItemPedidoPago cortesia =
        new ItemPedidoPago(
            UUID.randomUUID(), UUID.randomUUID(), "Pista", null, null, BigDecimal.ZERO);

    assertThat(pedido(BigDecimal.ZERO, List.of(cortesia)).valorTotal()).isEqualByComparingTo("0");
  }

  @Test
  void missingOrNegativeValuesAreInvalid() {
    assertThatThrownBy(() -> pedido(null, List.of(pista())))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("valorTotal");
    assertThatThrownBy(() -> pedido(new BigDecimal("-1"), List.of(pista())))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("valorTotal");
    assertThatThrownBy(
            () ->
                new ItemPedidoPago(UUID.randomUUID(), UUID.randomUUID(), "Pista", null, null, null))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("precoUnitario");
    assertThatThrownBy(
            () ->
                new ItemPedidoPago(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "Pista",
                    null,
                    null,
                    new BigDecimal("-0.01")))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("precoUnitario");
  }

  @Test
  void ticketDataCopiesTheOrderAndTheItem() {
    ItemPedidoPago item = numerado();
    UUID ingresso = UUID.randomUUID();
    Instant emitido = Instant.parse("2026-12-01T15:30:05Z");

    DadosIngresso dados =
        pedido(List.of(item)).dadosIngresso(item, ingresso, "7K3M-Q9TB-2XHR", emitido);

    assertThat(dados)
        .isEqualTo(
            new DadosIngresso(
                ingresso,
                "7K3M-Q9TB-2XHR",
                EVENTO,
                "Festival de Verão",
                EVENTO_DATA,
                "Arena Porto Alegre",
                "Cadeira Inferior",
                "Fila C, 12",
                "Maria Silva",
                emitido));
  }

  @Test
  void issuedTicketHasTheCopiesThePriceAndTheDocument() {
    ItemPedidoPago item = numerado();
    PedidoPago pedido = pedido(List.of(item));
    DadosIngresso dados =
        pedido.dadosIngresso(
            item, UUID.randomUUID(), "7K3M-Q9TB-2XHR", Instant.parse("2026-12-01T15:30:05Z"));

    Ingresso ingresso =
        Ingresso.emitido(pedido, item, dados, new DocumentoIngresso("token", "x.pdf"));

    assertThat(ingresso.estado()).isEqualTo(EstadoIngresso.EMITIDO);
    assertThat(ingresso.pedidoId()).isEqualTo(PEDIDO);
    assertThat(ingresso.itemPedidoId()).isEqualTo(item.itemPedidoId());
    assertThat(ingresso.setorId()).isEqualTo(item.setorId());
    assertThat(ingresso.assentoId()).isEqualTo(item.assentoId());
    assertThat(ingresso.clienteId()).isEqualTo(CLIENTE);
    assertThat(ingresso.titularNome()).isEqualTo("Maria Silva");
    assertThat(ingresso.precoUnitario()).isEqualTo(PRECO);
    assertThat(ingresso.qrToken()).isEqualTo("token");
    assertThat(ingresso.pdfRef()).isEqualTo("x.pdf");
  }

  @Test
  void orderWithoutItemsIsInvalid() {
    assertThatThrownBy(() -> pedido(List.of()))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("itens");
    assertThatThrownBy(() -> pedido(null)).isInstanceOf(MensagemInvalidaException.class);
    List<ItemPedidoPago> withNull = new ArrayList<>();
    withNull.add(null);
    assertThatThrownBy(() -> pedido(withNull)).isInstanceOf(MensagemInvalidaException.class);
  }

  @Test
  void missingFieldsAreInvalid() {
    assertThatThrownBy(
            () ->
                new PedidoPago(
                    null,
                    EVENTO,
                    "Show",
                    EVENTO_DATA,
                    "Arena",
                    CLIENTE,
                    "Ana",
                    "a@x.com",
                    BigDecimal.TEN,
                    List.of(pista())))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("pedidoId");
    assertThatThrownBy(
            () ->
                new PedidoPago(
                    PEDIDO,
                    EVENTO,
                    "Show",
                    EVENTO_DATA,
                    "Arena",
                    CLIENTE,
                    "Ana",
                    " ",
                    BigDecimal.TEN,
                    List.of(pista())))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("clienteEmail");
    assertThatThrownBy(
            () -> new ItemPedidoPago(UUID.randomUUID(), null, "Pista", null, null, PRECO))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("setorId");
  }

  @Test
  void seatNeedsBothIdAndLabel() {
    assertThatThrownBy(
            () ->
                new ItemPedidoPago(
                    UUID.randomUUID(), UUID.randomUUID(), "A", UUID.randomUUID(), null, PRECO))
        .isInstanceOf(MensagemInvalidaException.class);
    assertThatThrownBy(
            () ->
                new ItemPedidoPago(
                    UUID.randomUUID(), UUID.randomUUID(), "A", null, "Fila C, 12", PRECO))
        .isInstanceOf(MensagemInvalidaException.class);
  }

  @Test
  void repeatedItemOrSeatIsInvalid() {
    ItemPedidoPago item = numerado();
    ItemPedidoPago sameSeat =
        new ItemPedidoPago(
            UUID.randomUUID(), item.setorId(), "A", item.assentoId(), "Fila C, 12", PRECO);

    assertThatThrownBy(() -> pedido(List.of(item, item)))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("itemPedidoId");
    assertThatThrownBy(() -> pedido(List.of(item, sameSeat)))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("assentoId");
  }
}
