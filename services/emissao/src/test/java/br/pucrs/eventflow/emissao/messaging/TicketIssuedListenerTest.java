package br.pucrs.eventflow.emissao.messaging;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import br.pucrs.eventflow.emissao.application.NotificacaoService;
import br.pucrs.eventflow.emissao.domain.MensagemInvalidaException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Reading of ticket.issued by the consumer (US-36, design D2). */
class TicketIssuedListenerTest {

  static final String PEDIDO = "0b9d5e2c-7a14-4f3e-8c61-5d2e9a4b7c30";

  private final NotificacaoService notificacoes = mock(NotificacaoService.class);
  private final TicketIssuedListener listener =
      new TicketIssuedListener(notificacoes, JsonMapper.builder().build());

  static String ticketIssued(String eventType, int version, String pedidoId, String email) {
    String template =
        """
        {
          "eventId": "6f1c2a7e-3d4b-4c55-9a1e-2b7d9c0e8f11",
          "eventType": "%s",
          "schemaVersion": %d,
          "timestamp": "2026-12-01T15:30:05Z",
          "source": "emissao",
          "aggregateId": "%s",
          "payload": {
            "pedidoId": %s,
            "clienteNome": "Maria Silva",
            "clienteEmail": %s,
            "valorTotal": 340.00,
            "emitidoEm": "2026-12-01T15:30:05Z",
            "ingressos": []
          }
        }
        """;
    return template.formatted(eventType, version, PEDIDO, pedidoId, email);
  }

  static ConsumerRecord<String, String> record(String value) {
    return new ConsumerRecord<>("emissao.ingressos", 0, 0L, PEDIDO, value);
  }

  @Test
  void ticketIssuedRegistersTheReceipt() {
    listener.onMessage(
        record(ticketIssued("ticket.issued", 1, "\"" + PEDIDO + "\"", "\"maria@example.com\"")));

    verify(notificacoes)
        .registrar(
            UUID.fromString(PEDIDO), "maria@example.com", "6f1c2a7e-3d4b-4c55-9a1e-2b7d9c0e8f11");
  }

  @Test
  void otherEventTypesAreIgnored() {
    listener.onMessage(
        record(ticketIssued("ticket.used", 1, "\"" + PEDIDO + "\"", "\"maria@example.com\"")));

    verifyNoInteractions(notificacoes);
  }

  @Test
  void invalidMessagesAreRefused() {
    String okPedido = "\"" + PEDIDO + "\"";
    for (String message :
        new String[] {
          "not json",
          ticketIssued("ticket.issued", 2, okPedido, "\"maria@example.com\""),
          ticketIssued("ticket.issued", 1, "null", "\"maria@example.com\""),
          ticketIssued("ticket.issued", 1, "\"x\"", "\"maria@example.com\""),
          ticketIssued("ticket.issued", 1, okPedido, "null"),
          ticketIssued("ticket.issued", 1, okPedido, "\" \"")
        }) {
      assertThatThrownBy(() -> listener.onMessage(record(message)))
          .as(message)
          .isInstanceOf(MensagemInvalidaException.class);
    }
    assertThatThrownBy(() -> listener.onMessage(record(null)))
        .isInstanceOf(MensagemInvalidaException.class);
    verifyNoInteractions(notificacoes);
  }
}
