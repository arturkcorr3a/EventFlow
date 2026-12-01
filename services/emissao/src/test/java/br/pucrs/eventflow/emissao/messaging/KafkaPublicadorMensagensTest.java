package br.pucrs.eventflow.emissao.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.emissao.application.MensagemOutbox;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The message contract, without a broker (docs/estrutura-mensageria-kafka.md, section 4). */
@SuppressWarnings("unchecked")
class KafkaPublicadorMensagensTest {

  private final JsonMapper json = JsonMapper.builder().build();
  private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
  private final KafkaPublicadorMensagens publicador = new KafkaPublicadorMensagens(kafka, json);

  private static MensagemOutbox message(String aggregateType) {
    return new MensagemOutbox(
        UUID.randomUUID(),
        7,
        aggregateType,
        UUID.randomUUID(),
        "ticket.issued",
        "{\"nome\":\"Show\",\"setores\":[]}",
        Instant.parse("2026-12-01T12:00:00Z"));
  }

  @Test
  void envelopeCarriesTheCommonFieldsAndThePayload() {
    MensagemOutbox m = message("PEDIDO");

    JsonNode envelope = json.readTree(publicador.envelope(m));

    assertThat(envelope.path("eventId").asString()).isEqualTo(m.id().toString());
    assertThat(envelope.path("eventType").asString()).isEqualTo("ticket.issued");
    assertThat(envelope.path("schemaVersion").asInt()).isEqualTo(1);
    assertThat(envelope.path("timestamp").asString()).isEqualTo("2026-12-01T12:00:00Z");
    assertThat(envelope.path("source").asString()).isEqualTo("emissao");
    assertThat(envelope.path("aggregateId").asString()).isEqualTo(m.agregadoId().toString());
    assertThat(envelope.path("payload").path("nome").asString()).isEqualTo("Show");
    assertThat(envelope.path("payload").path("setores").isArray()).isTrue();
  }

  @Test
  void publishesToTheTopicOfTheAggregateKeyedByItsId() {
    MensagemOutbox m = message("PEDIDO");
    when(kafka.send(eq("emissao.ingressos"), eq(m.agregadoId().toString()), any(String.class)))
        .thenReturn(CompletableFuture.completedFuture(null));

    publicador.publicar(m);

    verify(kafka).send(eq("emissao.ingressos"), eq(m.agregadoId().toString()), any(String.class));
  }

  @Test
  void brokerFailureSurfacesAsAnException() {
    MensagemOutbox m = message("PEDIDO");
    when(kafka.send(any(String.class), any(String.class), any(String.class)))
        .thenReturn(CompletableFuture.failedFuture(new RuntimeException("no broker")));

    assertThatThrownBy(() -> publicador.publicar(m)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void unknownAggregateTypeIsRefusedWithoutSending() {
    assertThatThrownBy(() -> publicador.publicar(message("OUTRO")))
        .isInstanceOf(IllegalStateException.class);
    verify(kafka, never()).send(any(String.class), any(String.class), any(String.class));
  }
}
