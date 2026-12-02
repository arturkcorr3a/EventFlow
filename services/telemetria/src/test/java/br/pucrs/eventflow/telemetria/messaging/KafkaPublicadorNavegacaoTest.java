package br.pucrs.eventflow.telemetria.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import br.pucrs.eventflow.telemetria.domain.TipoNavegacao;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class KafkaPublicadorNavegacaoTest {

  private final JsonMapper json = JsonMapper.builder().build();

  @Test
  @SuppressWarnings("unchecked")
  void publishesEnvelopeWithSessionIdAsPartitionKey() {
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    when(kafka.send(anyString(), anyString(), anyString()))
        .thenReturn(CompletableFuture.completedFuture(null));
    KafkaPublicadorNavegacao publisher = new KafkaPublicadorNavegacao(kafka, json);
    UUID id = UUID.randomUUID();
    UUID eventoId = UUID.randomUUID();
    UUID setorId = UUID.randomUUID();
    Instant ocorridoEm = Instant.parse("2026-12-01T15:10:00Z");
    EventoNavegacao evento =
        new EventoNavegacao(
            id, eventoId, "sess-abc", null, TipoNavegacao.SELECAO_ASSENTO, setorId, ocorridoEm);

    publisher.publicar(evento);

    ArgumentCaptor<String> valueCaptor = ArgumentCaptor.forClass(String.class);
    verify(kafka).send(eq("telemetria.navegacao"), eq("sess-abc"), valueCaptor.capture());
    JsonNode node = json.readTree(valueCaptor.getValue());
    assertThat(node.path("eventId").asString()).isEqualTo(id.toString());
    assertThat(node.path("eventType").asString()).isEqualTo("navigation.recorded");
    assertThat(node.path("schemaVersion").asInt()).isEqualTo(1);
    assertThat(node.path("source").asString()).isEqualTo("telemetria");
    assertThat(node.path("aggregateId").asString()).isEqualTo(eventoId.toString());
    assertThat(node.path("payload").path("sessaoId").asString()).isEqualTo("sess-abc");
    assertThat(node.path("payload").path("clienteId").isNull()).isTrue();
    assertThat(node.path("payload").path("tipo").asString()).isEqualTo("SELECAO_ASSENTO");
    assertThat(node.path("payload").path("setorId").asString()).isEqualTo(setorId.toString());
  }

  @Test
  @SuppressWarnings("unchecked")
  void swallowsSynchronousAndAsynchronousBrokerFailures() {
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    when(kafka.send(anyString(), anyString(), anyString()))
        .thenThrow(new RuntimeException("broker down"))
        .thenReturn(CompletableFuture.failedFuture(new RuntimeException("async failure")));
    KafkaPublicadorNavegacao publisher = new KafkaPublicadorNavegacao(kafka, json);
    EventoNavegacao evento =
        new EventoNavegacao(
            UUID.randomUUID(),
            UUID.randomUUID(),
            "sess-fail",
            UUID.randomUUID(),
            TipoNavegacao.INICIO_CHECKOUT,
            null,
            Instant.parse("2026-12-01T15:10:00Z"));

    assertThatCode(() -> publisher.publicar(evento)).doesNotThrowAnyException();
    assertThatCode(() -> publisher.publicar(evento)).doesNotThrowAnyException();
  }
}
