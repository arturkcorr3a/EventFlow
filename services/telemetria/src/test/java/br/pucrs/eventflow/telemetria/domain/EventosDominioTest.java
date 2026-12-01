package br.pucrs.eventflow.telemetria.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventosDominioTest {

  private static final UUID ID = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-12-01T15:00:00Z");

  @Test
  void validatesEventoPublicadoAndSetorPublicado() {
    SetorPublicado setor = new SetorPublicado(ID, " Pista ", TipoSetor.PISTA, 100);
    EventoPublicado evento = new EventoPublicado(ID, ID, " Show ", NOW, " Arena ", List.of(setor));

    assertThat(setor.nome()).isEqualTo("Pista");
    assertThat(evento.nome()).isEqualTo("Show");
    assertThat(evento.local()).isEqualTo("Arena");
    assertThat(evento.setores()).containsExactly(setor);

    assertThatThrownBy(() -> new SetorPublicado(null, "Pista", TipoSetor.PISTA, 10))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new SetorPublicado(ID, " ", TipoSetor.PISTA, 10))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new SetorPublicado(ID, "Pista", null, 10))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new SetorPublicado(ID, "Pista", TipoSetor.NUMERADO, 0))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new EventoPublicado(null, ID, "Show", NOW, "Arena", List.of()))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new EventoPublicado(ID, null, "Show", NOW, "Arena", List.of()))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new EventoPublicado(ID, ID, " ", NOW, "Arena", List.of()))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new EventoPublicado(ID, ID, "Show", null, "Arena", List.of()))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new EventoPublicado(ID, ID, "Show", NOW, " ", List.of()))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new EventoPublicado(ID, ID, "Show", NOW, "Arena", null))
        .isInstanceOf(TelemetriaInvalidaException.class);
  }

  @Test
  void validatesEventoReserva() {
    ItemReserva item = new ItemReserva(ID, ID, null, BigDecimal.TEN);
    EventoReserva reserva =
        new EventoReserva(
            ID, ID, ID, EstadoReserva.ATIVA, NOW, NOW.plusSeconds(600), null, List.of(item));
    assertThat(reserva.itens()).containsExactly(item);

    assertThatThrownBy(() -> new ItemReserva(null, ID, null, BigDecimal.ONE))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new ItemReserva(ID, null, null, BigDecimal.ONE))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new ItemReserva(ID, ID, null, BigDecimal.valueOf(-1)))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(
            () ->
                new EventoReserva(null, ID, ID, EstadoReserva.ATIVA, NOW, NOW, null, List.of(item)))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(
            () -> new EventoReserva(ID, ID, ID, EstadoReserva.EXPIRADA, NOW, NOW, NOW, List.of()))
        .isInstanceOf(TelemetriaInvalidaException.class);
  }

  @Test
  void validatesPedidoPago() {
    ItemPedidoPago item =
        new ItemPedidoPago(ID, ID, " Cadeira ", ID, "Fila A, 1", BigDecimal.valueOf(120));
    PedidoPago pedido = new PedidoPago(ID, ID, ID, ID, BigDecimal.valueOf(120), NOW, List.of(item));

    assertThat(item.setorNome()).isEqualTo("Cadeira");
    assertThat(pedido.itens()).containsExactly(item);

    assertThatThrownBy(() -> new ItemPedidoPago(null, ID, "S", null, null, BigDecimal.ONE))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new ItemPedidoPago(ID, null, "S", null, null, BigDecimal.ONE))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new ItemPedidoPago(ID, ID, " ", null, null, BigDecimal.ONE))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new ItemPedidoPago(ID, ID, "S", null, null, BigDecimal.valueOf(-5)))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(
            () -> new PedidoPago(ID, ID, ID, ID, BigDecimal.valueOf(-1), NOW, List.of(item)))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new PedidoPago(ID, ID, ID, ID, BigDecimal.ONE, NOW, List.of()))
        .isInstanceOf(TelemetriaInvalidaException.class);
  }

  @Test
  void validatesIngressosEmitidos() {
    ItemIngressoEmitido item = new ItemIngressoEmitido(ID, ID, ID, null, " EF-001 ");
    IngressosEmitidos emitidos = new IngressosEmitidos(ID, ID, ID, NOW, List.of(item));

    assertThat(item.codigo()).isEqualTo("EF-001");
    assertThat(emitidos.ingressos()).containsExactly(item);

    assertThatThrownBy(() -> new ItemIngressoEmitido(null, ID, ID, null, "EF-1"))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new ItemIngressoEmitido(ID, null, ID, null, "EF-1"))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new ItemIngressoEmitido(ID, ID, null, null, "EF-1"))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new ItemIngressoEmitido(ID, ID, ID, null, " "))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new IngressosEmitidos(null, ID, ID, NOW, List.of(item)))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new IngressosEmitidos(ID, ID, ID, NOW, List.of()))
        .isInstanceOf(TelemetriaInvalidaException.class);
  }
}
