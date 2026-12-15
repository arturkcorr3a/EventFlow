package br.pucrs.eventflow.checkout.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/** Creation of an order and every transition of the state machine of US-27. */
class PedidoTest {

  static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  static final Instant DEADLINE = NOW.plusSeconds(600);
  static final Duration MARGEM_CONFIRMACAO = Duration.ofSeconds(10);
  static final UUID CLIENTE = UUID.randomUUID();

  // ---------------------------------------------------------------- creation

  @Test
  void newOrderIsCreatedWithTheReservationDeadlineAndTotal() {
    UUID reservaId = UUID.randomUUID();
    Pedido pedido =
        Pedido.criar(
            reservaId, cliente(), evento(), DEADLINE, List.of(item("100.00"), item("150.50")), NOW);

    assertThat(pedido.estado()).isEqualTo(EstadoPedido.CRIADO);
    assertThat(pedido.reservaId()).isEqualTo(reservaId);
    assertThat(pedido.valorTotal()).isEqualByComparingTo("250.50");
    assertThat(pedido.expiraEm()).isEqualTo(DEADLINE);
    assertThat(pedido.criadoEm()).isEqualTo(NOW);
    assertThat(pedido.versao()).isZero();
    assertThat(pedido.itens()).hasSize(2);
  }

  @Test
  void ownerIsTheCustomer() {
    Pedido pedido = em(EstadoPedido.CRIADO);

    assertThat(pedido.isOwnedBy(CLIENTE)).isTrue();
    assertThat(pedido.isOwnedBy(UUID.randomUUID())).isFalse();
  }

  @Test
  void orderNeedsAnItem() {
    assertThatThrownBy(
            () -> Pedido.criar(UUID.randomUUID(), cliente(), evento(), DEADLINE, List.of(), NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void orderRequiresItsFields() {
    assertThatThrownBy(
            () -> Pedido.criar(null, cliente(), evento(), DEADLINE, List.of(item("1")), NOW))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () ->
                Pedido.criar(UUID.randomUUID(), cliente(), evento(), null, List.of(item("1")), NOW))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void copiesRequireTheirFields() {
    assertThatThrownBy(() -> new DadosCliente(CLIENTE, " ", "maria@example.com"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DadosCliente(CLIENTE, "Maria", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DadosEvento(UUID.randomUUID(), "Festival", null, "Arena"))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new DadosEvento(UUID.randomUUID(), "Festival", NOW, ""))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void itemPriceMustNotBeNegative() {
    assertThatThrownBy(() -> item("-0.01")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ItemPedido.of(UUID.randomUUID(), "", null, null, BigDecimal.ONE))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void standingPlaceHasNoSeat() {
    ItemPedido item = ItemPedido.of(UUID.randomUUID(), "Pista", null, null, BigDecimal.TEN);

    assertThat(item.assentoId()).isNull();
    assertThat(item.assentoRotulo()).isNull();
  }

  // ---------------------------------------------------------------- allowed transitions

  static Stream<Arguments> allowed() {
    return Stream.of(
        Arguments.of(
            EstadoPedido.CRIADO, MotivoTransicao.RESERVA_CONFIRMADA, EstadoPedido.RESERVADO),
        Arguments.of(
            EstadoPedido.RESERVADO, MotivoTransicao.PAGAMENTO_INICIADO, EstadoPedido.AGUARDANDO),
        Arguments.of(
            EstadoPedido.AGUARDANDO, MotivoTransicao.PAGAMENTO_APROVADO, EstadoPedido.PAGO),
        Arguments.of(
            EstadoPedido.RESERVADO, MotivoTransicao.RESERVA_EXPIRADA, EstadoPedido.EXPIRADO),
        Arguments.of(
            EstadoPedido.AGUARDANDO, MotivoTransicao.RESERVA_EXPIRADA, EstadoPedido.EXPIRADO),
        Arguments.of(
            EstadoPedido.RESERVADO, MotivoTransicao.RESERVA_CANCELADA, EstadoPedido.EXPIRADO),
        Arguments.of(
            EstadoPedido.AGUARDANDO, MotivoTransicao.RESERVA_CANCELADA, EstadoPedido.EXPIRADO),
        Arguments.of(
            EstadoPedido.AGUARDANDO, MotivoTransicao.PAGAMENTO_RECUSADO, EstadoPedido.RESERVADO),
        Arguments.of(
            EstadoPedido.AGUARDANDO, MotivoTransicao.PAGAMENTO_FALHOU, EstadoPedido.RESERVADO));
  }

  @ParameterizedTest(name = "{0} --{1}--> {2}")
  @MethodSource("allowed")
  void allowedTransitionIsAccepted(
      EstadoPedido origem, MotivoTransicao motivo, EstadoPedido destino) {
    Pedido pedido = em(origem);
    Instant at = NOW.plusSeconds(60);

    ResultadoTransicao resultado = pedido.aplicar(motivo, at);

    assertThat(resultado.aceita()).isTrue();
    assertThat(resultado.pedido().estado()).isEqualTo(destino);
    assertThat(resultado.pedido().id()).isEqualTo(pedido.id());
    assertThat(resultado.pedido().versao()).isEqualTo(pedido.versao());
    TransicaoPedido transicao = resultado.transicao();
    assertThat(transicao.pedidoId()).isEqualTo(pedido.id());
    assertThat(transicao.origem()).isEqualTo(origem);
    assertThat(transicao.destino()).isEqualTo(destino);
    assertThat(transicao.motivo()).isEqualTo(motivo);
    assertThat(transicao.ocorridoEm()).isEqualTo(at);
  }

  @Test
  void expirationDoesNotLookAtTheClock() {
    // The Inventário owns the deadline: its reservation.expired is the trigger (design D1).
    ResultadoTransicao resultado =
        em(EstadoPedido.RESERVADO).aplicar(MotivoTransicao.RESERVA_EXPIRADA, NOW);

    assertThat(resultado.aceita()).isTrue();
  }

  // ---------------------------------------------------------------- rejected transitions

  /** Every pair of state and reason that is not in {@link #allowed()}. */
  static Stream<Arguments> rejected() {
    List<Arguments> pairs = new ArrayList<>();
    List<List<Object>> allowed =
        allowed().map(arguments -> List.of(arguments.get()[0], arguments.get()[1])).toList();
    for (EstadoPedido estado : EstadoPedido.values()) {
      for (MotivoTransicao motivo : MotivoTransicao.values()) {
        if (!allowed.contains(List.of(estado, motivo))) {
          pairs.add(Arguments.of(estado, motivo));
        }
      }
    }
    return pairs.stream();
  }

  @ParameterizedTest(name = "{0} --{1}--> rejected")
  @MethodSource("rejected")
  void anyOtherTransitionIsRejected(EstadoPedido origem, MotivoTransicao motivo) {
    Pedido pedido = em(origem);

    ResultadoTransicao resultado = pedido.aplicar(motivo, NOW);

    assertThat(resultado.aceita()).isFalse();
    assertThat(resultado.pedido()).isSameAs(pedido);
    assertThat(resultado.transicao().origem()).isEqualTo(origem);
    assertThat(resultado.transicao().destino()).isEqualTo(motivo.destino());
    assertThat(resultado.transicao().motivo()).isEqualTo(motivo);
    assertThat(resultado.transicao().ocorridoEm()).isEqualTo(NOW);
  }

  @ParameterizedTest
  @EnumSource(MotivoTransicao.class)
  void paidOrderIsFinal(MotivoTransicao motivo) {
    assertThat(em(EstadoPedido.PAGO).aplicar(motivo, NOW).pedido().estado())
        .isEqualTo(EstadoPedido.PAGO);
  }

  @ParameterizedTest
  @EnumSource(MotivoTransicao.class)
  void expiredOrderIsFinal(MotivoTransicao motivo) {
    assertThat(em(EstadoPedido.EXPIRADO).aplicar(motivo, NOW).pedido().estado())
        .isEqualTo(EstadoPedido.EXPIRADO);
  }

  @Test
  void refusalAtTheDeadlineIsRejected() {
    ResultadoTransicao resultado =
        em(EstadoPedido.AGUARDANDO).aplicar(MotivoTransicao.PAGAMENTO_RECUSADO, DEADLINE);

    assertThat(resultado.aceita()).isFalse();
    assertThat(resultado.pedido().estado()).isEqualTo(EstadoPedido.AGUARDANDO);
  }

  @Test
  void refusalAfterTheDeadlineIsRejected() {
    ResultadoTransicao resultado =
        em(EstadoPedido.AGUARDANDO)
            .aplicar(MotivoTransicao.PAGAMENTO_RECUSADO, DEADLINE.plusSeconds(1));

    assertThat(resultado.aceita()).isFalse();
  }

  @Test
  void refusalJustBeforeTheDeadlineIsAccepted() {
    ResultadoTransicao resultado =
        em(EstadoPedido.AGUARDANDO)
            .aplicar(MotivoTransicao.PAGAMENTO_RECUSADO, DEADLINE.minusNanos(1000));

    assertThat(resultado.aceita()).isTrue();
  }

  @Test
  void failureAtTheDeadlineIsRejected() {
    ResultadoTransicao resultado =
        em(EstadoPedido.AGUARDANDO).aplicar(MotivoTransicao.PAGAMENTO_FALHOU, DEADLINE);

    assertThat(resultado.aceita()).isFalse();
    assertThat(resultado.pedido().estado()).isEqualTo(EstadoPedido.AGUARDANDO);
  }

  // ---------------------------------------------------------------- payment deadlines (US-30)

  @Test
  void approvalAtTheConfirmationMarginIsAccepted() {
    ResultadoTransicao resultado =
        em(EstadoPedido.AGUARDANDO)
            .aplicar(
                MotivoTransicao.PAGAMENTO_APROVADO, DEADLINE.minusSeconds(10), MARGEM_CONFIRMACAO);

    assertThat(resultado.aceita()).isTrue();
    assertThat(resultado.pedido().estado()).isEqualTo(EstadoPedido.PAGO);
  }

  @Test
  void approvalPastTheConfirmationMarginIsRejected() {
    ResultadoTransicao resultado =
        em(EstadoPedido.AGUARDANDO)
            .aplicar(
                MotivoTransicao.PAGAMENTO_APROVADO, DEADLINE.minusSeconds(9), MARGEM_CONFIRMACAO);

    assertThat(resultado.aceita()).isFalse();
    assertThat(resultado.pedido().estado()).isEqualTo(EstadoPedido.AGUARDANDO);
    assertThat(resultado.transicao().destino()).isEqualTo(EstadoPedido.PAGO);
  }

  @Test
  void approvalWithoutMarginIsRejectedAfterTheDeadline() {
    Pedido pedido = em(EstadoPedido.AGUARDANDO);

    assertThat(pedido.aplicar(MotivoTransicao.PAGAMENTO_APROVADO, DEADLINE).aceita()).isTrue();
    assertThat(
            pedido.aplicar(MotivoTransicao.PAGAMENTO_APROVADO, DEADLINE.plusNanos(1000)).aceita())
        .isFalse();
  }

  @Test
  void marginDoesNotChangeOtherReasons() {
    ResultadoTransicao resultado =
        em(EstadoPedido.AGUARDANDO)
            .aplicar(MotivoTransicao.RESERVA_EXPIRADA, DEADLINE, MARGEM_CONFIRMACAO);

    assertThat(resultado.aceita()).isTrue();
  }

  @Test
  void paymentStartsOnlyWhenReservedAndBeforeTheStartMargin() {
    Duration margem = Duration.ofSeconds(60);
    Pedido reservado = em(EstadoPedido.RESERVADO);

    assertThat(reservado.prazoParaIniciarPagamento(DEADLINE.minusSeconds(61), margem)).isTrue();
    assertThat(reservado.prazoParaIniciarPagamento(DEADLINE.minusSeconds(60), margem)).isFalse();
    assertThat(reservado.prazoParaIniciarPagamento(DEADLINE.minusSeconds(30), margem)).isFalse();
    assertThat(em(EstadoPedido.AGUARDANDO).prazoParaIniciarPagamento(NOW, margem)).isFalse();
  }

  @Test
  void transitionRequiresReasonAndInstant() {
    Pedido pedido = em(EstadoPedido.RESERVADO);

    assertThatThrownBy(() -> pedido.aplicar(null, NOW)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> pedido.aplicar(MotivoTransicao.PAGAMENTO_INICIADO, null))
        .isInstanceOf(NullPointerException.class);
  }

  // ---------------------------------------------------------------- fixtures

  /** An order in the given state, built as the database would return it. */
  static Pedido em(EstadoPedido estado) {
    Pedido criado =
        Pedido.criar(
            UUID.randomUUID(), cliente(), evento(), DEADLINE, List.of(item("100.00")), NOW);
    return new Pedido(
        criado.id(),
        criado.reservaId(),
        criado.cliente(),
        criado.evento(),
        estado,
        criado.valorTotal(),
        criado.expiraEm(),
        3,
        criado.criadoEm(),
        criado.itens());
  }

  static DadosCliente cliente() {
    return new DadosCliente(CLIENTE, "Maria Silva", "maria@example.com");
  }

  static DadosEvento evento() {
    return new DadosEvento(
        UUID.randomUUID(), "Festival de Verão", NOW.plusSeconds(86_400), "Arena Porto Alegre");
  }

  static ItemPedido item(String preco) {
    return ItemPedido.of(
        UUID.randomUUID(), "Cadeira Inferior", UUID.randomUUID(), null, new BigDecimal(preco));
  }
}
