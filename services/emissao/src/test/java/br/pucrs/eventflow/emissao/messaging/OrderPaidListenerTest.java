package br.pucrs.eventflow.emissao.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import br.pucrs.eventflow.emissao.application.EmissaoIngressosService;
import br.pucrs.eventflow.emissao.domain.MensagemInvalidaException;
import br.pucrs.eventflow.emissao.domain.PedidoPago;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

/** Reading of order.paid by the consumer (US-34, design D2). */
class OrderPaidListenerTest {

  static final String PEDIDO = "0b9d5e2c-7a14-4f3e-8c61-5d2e9a4b7c30";

  private final EmissaoIngressosService emissao = mock(EmissaoIngressosService.class);
  private final OrderPaidListener listener =
      new OrderPaidListener(emissao, JsonMapper.builder().build());

  /** The example of section 4 of docs/estrutura-mensageria-kafka.md, with a standing place. */
  static String orderPaid(String eventType, int schemaVersion, String itens) {
    String template =
        """
        {
          "eventId": "6f1c2a7e-3d4b-4c55-9a1e-2b7d9c0e8f11",
          "eventType": "%s",
          "schemaVersion": %d,
          "timestamp": "2026-11-04T18:30:00Z",
          "source": "checkout",
          "aggregateId": "%s",
          "payload": {
            "pedidoId": "%s",
            "reservaId": "e2a4c6f8-1b3d-4e5f-9a7b-c8d0e2f4a6b8",
            "eventoId": "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d",
            "eventoNome": "Festival de Verão",
            "eventoDataHora": "2027-01-15T22:00:00Z",
            "eventoLocal": "Arena Porto Alegre",
            "clienteId": "5c6d7e8f-9a0b-4c1d-8e2f-3a4b5c6d7e8f",
            "clienteNome": "Maria Silva",
            "clienteEmail": "maria@example.com",
            "valorTotal": 340.00,
            "pagoEm": "2026-11-04T18:30:00Z",
            "itens": %s
          }
        }
        """;
    return template.formatted(eventType, schemaVersion, PEDIDO, PEDIDO, itens);
  }

  static final String ITENS =
      """
      [
        {
          "itemPedidoId": "7d8e9f0a-1b2c-4d3e-8f4a-5b6c7d8e9f0a",
          "setorId": "9e0f1a2b-3c4d-4e5f-8a6b-7c8d9e0f1a2b",
          "setorNome": "Cadeira Inferior",
          "assentoId": "1f2a3b4c-5d6e-4f7a-8b9c-0d1e2f3a4b5c",
          "assentoRotulo": "Fila C, assento 12",
          "precoUnitario": 250.00
        },
        {
          "itemPedidoId": "8e9f0a1b-2c3d-4e4f-9a5b-6c7d8e9f0a1b",
          "setorId": "0f1a2b3c-4d5e-4f6a-8b7c-8d9e0f1a2b3c",
          "setorNome": "Pista",
          "assentoId": null,
          "assentoRotulo": null,
          "precoUnitario": 90.00
        }
      ]
      """;

  static ConsumerRecord<String, String> record(String value) {
    return new ConsumerRecord<>("checkout.pedidos", 0, 0L, PEDIDO, value);
  }

  @Test
  void orderPaidIsIssuedWithTheMessageId() {
    listener.onMessage(record(orderPaid("order.paid", 1, ITENS)));

    ArgumentCaptor<PedidoPago> pedido = ArgumentCaptor.forClass(PedidoPago.class);
    verify(emissao)
        .emitir(
            pedido.capture(), eq("6f1c2a7e-3d4b-4c55-9a1e-2b7d9c0e8f11"), eq("checkout.pedidos"));
    assertThat(pedido.getValue().pedidoId()).isEqualTo(UUID.fromString(PEDIDO));
    assertThat(pedido.getValue().eventoNome()).isEqualTo("Festival de Verão");
    assertThat(pedido.getValue().eventoDataHora()).isEqualTo(Instant.parse("2027-01-15T22:00:00Z"));
    assertThat(pedido.getValue().clienteEmail()).isEqualTo("maria@example.com");
    assertThat(pedido.getValue().itens()).hasSize(2);
    assertThat(pedido.getValue().itens().get(0).assentoRotulo()).isEqualTo("Fila C, assento 12");
    assertThat(pedido.getValue().itens().get(1).assentoId()).isNull();
    assertThat(pedido.getValue().valorTotal()).isEqualByComparingTo("340.00");
    assertThat(pedido.getValue().itens().get(0).precoUnitario()).isEqualByComparingTo("250.00");
  }

  @Test
  void otherEventTypesAreIgnored() {
    listener.onMessage(record(orderPaid("order.status-changed", 1, ITENS)));

    verifyNoInteractions(emissao);
  }

  @Test
  void textThatIsNotJsonIsInvalid() {
    assertThatThrownBy(() -> listener.onMessage(record("not json")))
        .isInstanceOf(MensagemInvalidaException.class);
    assertThatThrownBy(() -> listener.onMessage(record(null)))
        .isInstanceOf(MensagemInvalidaException.class);
    verifyNoInteractions(emissao);
  }

  @Test
  void unknownSchemaVersionIsInvalid() {
    assertThatThrownBy(() -> listener.onMessage(record(orderPaid("order.paid", 2, ITENS))))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("schemaVersion");
    verifyNoInteractions(emissao);
  }

  @Test
  void orderWithoutItemsIsInvalid() {
    assertThatThrownBy(() -> listener.onMessage(record(orderPaid("order.paid", 1, "[]"))))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("itens");
    assertThatThrownBy(() -> listener.onMessage(record(orderPaid("order.paid", 1, "null"))))
        .isInstanceOf(MensagemInvalidaException.class);
    verifyNoInteractions(emissao);
  }

  @Test
  void malformedFieldsAreInvalid() {
    String badUuid =
        orderPaid("order.paid", 1, ITENS)
            .replace("\"pedidoId\": \"" + PEDIDO, "\"pedidoId\": \"not-a-uuid");
    String badDate =
        orderPaid("order.paid", 1, ITENS).replace("2027-01-15T22:00:00Z", "15/01/2027 19:00");
    String noEventId = orderPaid("order.paid", 1, ITENS).replace("\"eventId\"", "\"id\"");
    String priceAsText =
        orderPaid("order.paid", 1, ITENS)
            .replace("\"precoUnitario\": 90.00", "\"precoUnitario\": \"90\"");

    assertThatThrownBy(() -> listener.onMessage(record(badDate)))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("eventoDataHora");
    assertThatThrownBy(() -> listener.onMessage(record(priceAsText)))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("precoUnitario");
    assertThatThrownBy(() -> listener.onMessage(record(noEventId)))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("eventId");
    assertThatThrownBy(() -> listener.onMessage(record(badUuid)))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("pedidoId");
    verify(emissao, org.mockito.Mockito.never()).emitir(any(), any(), any());
  }
}
