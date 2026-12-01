package br.pucrs.eventflow.telemetria.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.telemetria.domain.AtualizacaoMetrica;
import br.pucrs.eventflow.telemetria.domain.MetricaJanela;
import br.pucrs.eventflow.telemetria.domain.MetricasAcumuladas;
import br.pucrs.eventflow.telemetria.domain.OcupacaoSetor;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class WebSocketMetricaBroadcasterTest {

  private final JsonMapper json = JsonMapper.builder().build();

  @Test
  void broadcastsOnlyToSessionsSubscribedToThatEvent() throws Exception {
    WebSocketMetricaBroadcaster broadcaster = new WebSocketMetricaBroadcaster(json);
    UUID eventA = UUID.randomUUID();
    UUID eventB = UUID.randomUUID();

    WebSocketSession sessionA = mockSession(eventA);
    WebSocketSession sessionB = mockSession(eventB);
    broadcaster.afterConnectionEstablished(sessionA);
    broadcaster.afterConnectionEstablished(sessionB);

    Instant bucket = Instant.parse("2026-12-01T15:00:00Z");
    MetricaJanela janela =
        new MetricaJanela(eventA, bucket, 2, 1, new BigDecimal("100.00"), 1, 0, 0, 1);
    MetricasAcumuladas acumulado =
        MetricasAcumuladas.de(
            eventA, List.of(janela), List.of(new OcupacaoSetor(UUID.randomUUID(), "Pista", 50, 1)));

    broadcaster.publicar(new AtualizacaoMetrica(eventA, bucket, janela, acumulado));

    ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
    verify(sessionA).sendMessage(captor.capture());
    verify(sessionB, never()).sendMessage(any());

    JsonNode body = json.readTree(captor.getValue().getPayload());
    assertThat(body.path("eventoId").asString()).isEqualTo(eventA.toString());
    assertThat(body.path("acumulado").path("pedidosPagos").asInt()).isEqualTo(1);
    assertThat(body.path("acumulado").path("taxaConversao").decimalValue())
        .isEqualByComparingTo("0.5000");

    broadcaster.afterConnectionClosed(sessionA, CloseStatus.NORMAL);
    broadcaster.publicar(new AtualizacaoMetrica(eventA, bucket, janela, acumulado));
    verify(sessionA).sendMessage(any());
  }

  @Test
  void closesSessionWhenEventIdIsInvalid() throws Exception {
    WebSocketMetricaBroadcaster broadcaster = new WebSocketMetricaBroadcaster(json);
    WebSocketSession badSession = mock(WebSocketSession.class);
    when(badSession.getUri())
        .thenReturn(URI.create("ws://localhost:8085/api/telemetria/organizador/eventos/bad/ws"));

    broadcaster.afterConnectionEstablished(badSession);

    verify(badSession).close(CloseStatus.BAD_DATA);
  }

  private static WebSocketSession mockSession(UUID eventoId) {
    WebSocketSession session = mock(WebSocketSession.class);
    when(session.getId()).thenReturn(UUID.randomUUID().toString());
    when(session.isOpen()).thenReturn(true);
    when(session.getUri())
        .thenReturn(
            URI.create(
                "ws://localhost:8085/api/telemetria/organizador/eventos/" + eventoId + "/ws"));
    return session;
  }
}
