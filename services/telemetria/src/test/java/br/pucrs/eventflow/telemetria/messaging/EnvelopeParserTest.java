package br.pucrs.eventflow.telemetria.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.telemetria.domain.EstadoReserva;
import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import br.pucrs.eventflow.telemetria.domain.EventoPublicado;
import br.pucrs.eventflow.telemetria.domain.EventoReserva;
import br.pucrs.eventflow.telemetria.domain.IngressosEmitidos;
import br.pucrs.eventflow.telemetria.domain.PedidoPago;
import br.pucrs.eventflow.telemetria.domain.TipoNavegacao;
import br.pucrs.eventflow.telemetria.messaging.EnvelopeParser.Envelope;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class EnvelopeParserTest {

  private final EnvelopeParser parser = new EnvelopeParser(JsonMapper.builder().build());

  @Test
  void rejectsMalformedJsonAndMissingEnvelopeFields() {
    assertThatThrownBy(() -> parser.parseEnvelope("{invalid"))
        .isInstanceOf(MensagemInvalidaException.class);
    assertThatThrownBy(() -> parser.parseEnvelope("{}"))
        .isInstanceOf(MensagemInvalidaException.class);
    assertThatThrownBy(() -> parser.parseEnvelope(" "))
        .isInstanceOf(MensagemInvalidaException.class);
  }

  @Test
  void rejectsUnsupportedSchemaVersion() {
    String raw =
        """
        {
          "eventId": "%s",
          "eventType": "navigation.recorded",
          "schemaVersion": 99,
          "timestamp": "2026-12-01T15:00:00Z",
          "source": "telemetria",
          "aggregateId": "%s",
          "payload": {}
        }
        """
            .formatted(UUID.randomUUID(), UUID.randomUUID());

    Envelope envelope = parser.parseEnvelope(raw);
    assertThatThrownBy(() -> parser.parseNavegacao(envelope))
        .isInstanceOf(MensagemInvalidaException.class);
  }

  @Test
  void parsesAllFiveSupportedEventPayloads() {
    UUID id = UUID.randomUUID();
    Envelope navEnv =
        parser.parseEnvelope(
            """
            {
              "eventId": "%1$s",
              "eventType": "navigation.recorded",
              "schemaVersion": 1,
              "timestamp": "2026-12-01T15:00:00Z",
              "source": "telemetria",
              "aggregateId": "%1$s",
              "payload": {
                "eventoId": "%1$s",
                "sessaoId": "sess-1",
                "clienteId": null,
                "tipo": "VISUALIZACAO_EVENTO",
                "setorId": null,
                "ocorridoEm": "2026-12-01T15:00:00Z"
              }
            }
            """
                .formatted(id));
    EventoNavegacao nav = parser.parseNavegacao(navEnv);
    assertThat(nav.tipo()).isEqualTo(TipoNavegacao.VISUALIZACAO_EVENTO);

    Envelope pubEnv =
        parser.parseEnvelope(
            """
            {
              "eventId": "%1$s",
              "eventType": "event.published",
              "schemaVersion": 1,
              "timestamp": "2026-12-01T15:00:00Z",
              "source": "inventario",
              "aggregateId": "%1$s",
              "payload": {
                "eventoId": "%1$s",
                "organizadorUsuarioId": "%1$s",
                "nome": "Festival",
                "dataHora": "2027-01-15T22:00:00Z",
                "local": "Arena",
                "setores": [
                  {"setorId": "%1$s", "nome": "Pista", "tipo": "PISTA", "capacidade": 500}
                ]
              }
            }
            """
                .formatted(id));
    EventoPublicado pub = parser.parseEventoPublicado(pubEnv);
    assertThat(pub.setores()).hasSize(1);

    Envelope resEnv =
        parser.parseEnvelope(
            """
            {
              "eventId": "%1$s",
              "eventType": "reservation.created",
              "schemaVersion": 1,
              "timestamp": "2026-12-01T15:00:00Z",
              "source": "inventario",
              "aggregateId": "%1$s",
              "payload": {
                "reservaId": "%1$s",
                "eventoId": "%1$s",
                "clienteId": "%1$s",
                "estado": "ATIVA",
                "criadaEm": "2026-12-01T15:00:00Z",
                "expiraEm": "2026-12-01T15:10:00Z",
                "encerradaEm": null,
                "itens": [
                  {"setorId": "%1$s", "loteId": "%1$s", "assentoId": null, "precoUnitario": 100.00}
                ]
              }
            }
            """
                .formatted(id));
    EventoReserva res = parser.parseReserva(resEnv);
    assertThat(res.estado()).isEqualTo(EstadoReserva.ATIVA);

    Envelope paidEnv =
        parser.parseEnvelope(
            """
            {
              "eventId": "%1$s",
              "eventType": "order.paid",
              "schemaVersion": 1,
              "timestamp": "2026-12-01T15:00:00Z",
              "source": "checkout",
              "aggregateId": "%1$s",
              "payload": {
                "pedidoId": "%1$s",
                "reservaId": "%1$s",
                "eventoId": "%1$s",
                "clienteId": "%1$s",
                "valorTotal": 250.00,
                "pagoEm": "2026-12-01T15:05:00Z",
                "itens": [
                  {
                    "itemPedidoId": "%1$s",
                    "setorId": "%1$s",
                    "setorNome": "Pista",
                    "assentoId": null,
                    "assentoRotulo": null,
                    "precoUnitario": 250.00
                  }
                ]
              }
            }
            """
                .formatted(id));
    PedidoPago paid = parser.parsePedidoPago(paidEnv);
    assertThat(paid.itens()).hasSize(1);

    Envelope issuedEnv =
        parser.parseEnvelope(
            """
            {
              "eventId": "%1$s",
              "eventType": "ticket.issued",
              "schemaVersion": 1,
              "timestamp": "2026-12-01T15:00:00Z",
              "source": "emissao",
              "aggregateId": "%1$s",
              "payload": {
                "pedidoId": "%1$s",
                "eventoId": "%1$s",
                "clienteId": "%1$s",
                "emitidoEm": "2026-12-01T15:06:00Z",
                "ingressos": [
                  {
                    "ingressoId": "%1$s",
                    "itemPedidoId": "%1$s",
                    "setorId": "%1$s",
                    "assentoId": null,
                    "codigo": "EF-123"
                  }
                ]
              }
            }
            """
                .formatted(id));
    IngressosEmitidos issued = parser.parseIngressosEmitidos(issuedEnv);
    assertThat(issued.ingressos()).hasSize(1);
  }
}
