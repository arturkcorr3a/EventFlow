package br.pucrs.eventflow.checkout.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.checkout.domain.EstadoPedido;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import br.pucrs.eventflow.checkout.domain.Pedido;
import br.pucrs.eventflow.checkout.domain.ResultadoTransicao;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Payloads of sections 5.3 and 5.4 of docs/estrutura-mensageria-kafka.md (US-27, design D5). */
class PedidoEventPayloadTest {

  @Test
  void statusChangedCarriesTheTransition() {
    ResultadoTransicao recusa =
        Fixtures.pedido(EstadoPedido.AGUARDANDO)
            .aplicar(MotivoTransicao.PAGAMENTO_RECUSADO, Fixtures.NOW);

    NovaMensagem mensagem = PedidoEventPayload.message(recusa.pedido(), recusa.transicao());

    Pedido pedido = recusa.pedido();
    assertThat(mensagem.agregadoTipo()).isEqualTo("PEDIDO");
    assertThat(mensagem.agregadoId()).isEqualTo(pedido.id());
    assertThat(mensagem.tipoEvento()).isEqualTo("order.status-changed");
    assertThat(mensagem.payload())
        .containsExactly(
            Map.entry("pedidoId", pedido.id().toString()),
            Map.entry("reservaId", pedido.reservaId().toString()),
            Map.entry("eventoId", pedido.evento().id().toString()),
            Map.entry("clienteId", pedido.cliente().id().toString()),
            Map.entry("estadoOrigem", "AGUARDANDO"),
            Map.entry("estadoDestino", "RESERVADO"),
            Map.entry("motivo", "PAGAMENTO_RECUSADO"));
  }

  @Test
  void expirationChangesTheStatus() {
    ResultadoTransicao expiracao =
        Fixtures.pedido(EstadoPedido.RESERVADO)
            .aplicar(MotivoTransicao.RESERVA_EXPIRADA, Fixtures.NOW);

    NovaMensagem mensagem = PedidoEventPayload.message(expiracao.pedido(), expiracao.transicao());

    assertThat(mensagem.tipoEvento()).isEqualTo("order.status-changed");
    assertThat(mensagem.payload())
        .containsEntry("estadoDestino", "EXPIRADO")
        .containsEntry("motivo", "RESERVA_EXPIRADA");
  }

  @Test
  @SuppressWarnings("unchecked")
  void paidOrderCarriesTheCopiesForTheEmissao() {
    ResultadoTransicao aprovacao =
        Fixtures.pedido(EstadoPedido.AGUARDANDO)
            .aplicar(MotivoTransicao.PAGAMENTO_APROVADO, Fixtures.NOW);
    Pedido pedido = aprovacao.pedido();

    NovaMensagem mensagem = PedidoEventPayload.message(pedido, aprovacao.transicao());

    assertThat(mensagem.tipoEvento()).isEqualTo("order.paid");
    assertThat(mensagem.agregadoTipo()).isEqualTo("PEDIDO");
    Map<String, Object> payload = mensagem.payload();
    assertThat(payload)
        .containsEntry("pedidoId", pedido.id().toString())
        .containsEntry("reservaId", pedido.reservaId().toString())
        .containsEntry("eventoId", pedido.evento().id().toString())
        .containsEntry("eventoNome", "Festival de Verão")
        .containsEntry("eventoDataHora", "2027-01-15T22:00:00Z")
        .containsEntry("eventoLocal", "Arena Porto Alegre")
        .containsEntry("clienteId", Fixtures.CLIENTE.toString())
        .containsEntry("clienteNome", "Maria Silva")
        .containsEntry("clienteEmail", "maria@example.com")
        .containsEntry("pagoEm", "2026-12-01T12:00:00Z")
        .doesNotContainKeys("estadoOrigem", "estadoDestino", "motivo");
    assertThat((BigDecimal) payload.get("valorTotal")).isEqualByComparingTo("370.00");
    List<Map<String, Object>> itens = (List<Map<String, Object>>) payload.get("itens");
    assertThat(itens).hasSize(2);
    assertThat(itens.get(0))
        .containsEntry("itemPedidoId", pedido.itens().get(0).id().toString())
        .containsEntry("setorNome", "Cadeira Inferior")
        .containsEntry("assentoId", pedido.itens().get(0).assentoId().toString())
        .containsEntry("assentoRotulo", null)
        .containsKey("precoUnitario");
    assertThat(itens.get(1)).containsEntry("assentoId", null).containsEntry("setorNome", "Pista");
  }

  @Test
  void rejectedTransitionHasNoEvent() {
    ResultadoTransicao rejeitada =
        Fixtures.pedido(EstadoPedido.PAGO).aplicar(MotivoTransicao.RESERVA_EXPIRADA, Fixtures.NOW);

    assertThatThrownBy(() -> PedidoEventPayload.message(rejeitada.pedido(), rejeitada.transicao()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
