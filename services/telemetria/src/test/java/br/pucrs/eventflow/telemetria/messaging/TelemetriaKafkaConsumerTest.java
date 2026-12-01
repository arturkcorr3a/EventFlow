package br.pucrs.eventflow.telemetria.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import br.pucrs.eventflow.telemetria.application.IngestaoEventosService;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class TelemetriaKafkaConsumerTest {

  private final EnvelopeParser parser = new EnvelopeParser(JsonMapper.builder().build());

  @Test
  void ignoresOrderStatusChangedWithoutRecordingOrFailing() {
    IngestaoEventosService ingestao = mock(IngestaoEventosService.class);
    TelemetriaKafkaConsumer consumer = new TelemetriaKafkaConsumer(parser, ingestao);
    UUID id = UUID.randomUUID();
    String json =
        """
        {
          "eventId": "%1$s",
          "eventType": "order.status-changed",
          "schemaVersion": 1,
          "timestamp": "2026-12-01T15:00:00Z",
          "source": "checkout",
          "aggregateId": "%1$s",
          "payload": {
            "pedidoId": "%1$s",
            "estadoOrigem": "AGUARDANDO",
            "estadoDestino": "RESERVADO"
          }
        }
        """
            .formatted(id);

    consumer.onPedidos(new ConsumerRecord<>("checkout.pedidos", 0, 0, id.toString(), json));

    verifyNoInteractions(ingestao);
  }

  @Test
  void delegatesOrderPaidToIngestionService() {
    IngestaoEventosService ingestao = mock(IngestaoEventosService.class);
    TelemetriaKafkaConsumer consumer = new TelemetriaKafkaConsumer(parser, ingestao);
    UUID id = UUID.randomUUID();
    String json =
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
            "valorTotal": 100.00,
            "pagoEm": "2026-12-01T15:05:00Z",
            "itens": [
              {
                "itemPedidoId": "%1$s",
                "setorId": "%1$s",
                "setorNome": "Pista",
                "assentoId": null,
                "assentoRotulo": null,
                "precoUnitario": 100.00
              }
            ]
          }
        }
        """
            .formatted(id);

    consumer.onPedidos(new ConsumerRecord<>("checkout.pedidos", 0, 0, id.toString(), json));

    verify(ingestao).ingerirPedidoPago(eq(id.toString()), eq("checkout.pedidos"), any());
  }
}
