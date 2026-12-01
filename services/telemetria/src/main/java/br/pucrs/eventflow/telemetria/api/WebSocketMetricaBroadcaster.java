package br.pucrs.eventflow.telemetria.api;

import br.pucrs.eventflow.telemetria.application.PainelOrganizadorService;
import br.pucrs.eventflow.telemetria.application.PublicadorAtualizacaoMetrica;
import br.pucrs.eventflow.telemetria.domain.AtualizacaoMetrica;
import br.pucrs.eventflow.telemetria.domain.MetricaJanela;
import br.pucrs.eventflow.telemetria.domain.MetricasAcumuladas;
import br.pucrs.eventflow.telemetria.domain.OcupacaoSetor;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.json.JsonMapper;

/**
 * Broadcasts committed metric updates to WebSocket clients subscribed to an event (US-42.3).
 *
 * <p>Endpoint: {@code /api/telemetria/organizador/eventos/{eventoId}/ws} (guarded by {@code
 * ROLE_ORGANIZADOR} in {@code SecurityConfig}).
 */
@Component
class WebSocketMetricaBroadcaster extends TextWebSocketHandler
    implements PublicadorAtualizacaoMetrica {

  static final String PATH_PATTERN = "/api/telemetria/organizador/eventos/{eventoId}/ws";

  private static final Pattern EVENTO_ID_PATH =
      Pattern.compile("/api/telemetria/organizador/eventos/([^/]+)/ws/?$");
  private static final Logger log = LoggerFactory.getLogger(WebSocketMetricaBroadcaster.class);

  private final JsonMapper json;
  private final PainelOrganizadorService painelService;
  private final Map<UUID, Set<WebSocketSession>> sessionsByEvent = new ConcurrentHashMap<>();

  WebSocketMetricaBroadcaster(JsonMapper json, PainelOrganizadorService painelService) {
    this.json = json;
    this.painelService = painelService;
  }

  @Override
  public void afterConnectionEstablished(WebSocketSession session) throws Exception {
    UUID eventoId = extractEventoId(session.getUri());
    if (eventoId == null) {
      session.close(CloseStatus.BAD_DATA);
      return;
    }
    UUID organizadorId = extractOrganizadorId(session.getPrincipal());
    if (organizadorId == null || !painelService.pertenceAoOrganizador(eventoId, organizadorId)) {
      session.close(CloseStatus.POLICY_VIOLATION);
      return;
    }
    sessionsByEvent
        .computeIfAbsent(eventoId, ignored -> ConcurrentHashMap.newKeySet())
        .add(session);
  }

  @Override
  public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
    removeSession(session);
  }

  @Override
  public void handleTransportError(WebSocketSession session, Throwable exception) {
    removeSession(session);
  }

  @Override
  public void publicar(AtualizacaoMetrica atualizacao) {
    Set<WebSocketSession> subscribers = sessionsByEvent.get(atualizacao.eventoId());
    if (subscribers == null || subscribers.isEmpty()) {
      return;
    }
    TextMessage message = new TextMessage(json.writeValueAsString(toMessage(atualizacao)));
    for (WebSocketSession session : subscribers) {
      if (!session.isOpen()) {
        subscribers.remove(session);
        continue;
      }
      try {
        synchronized (session) {
          session.sendMessage(message);
        }
      } catch (IOException | RuntimeException error) {
        log.debug("Dropping broken WebSocket session {}: {}", session.getId(), error.getMessage());
        subscribers.remove(session);
      }
    }
  }

  private void removeSession(WebSocketSession session) {
    UUID eventoId = extractEventoId(session.getUri());
    if (eventoId == null) {
      return;
    }
    Set<WebSocketSession> subscribers = sessionsByEvent.get(eventoId);
    if (subscribers != null) {
      subscribers.remove(session);
    }
  }

  private static UUID extractEventoId(URI uri) {
    if (uri == null || uri.getPath() == null) {
      return null;
    }
    Matcher matcher = EVENTO_ID_PATH.matcher(uri.getPath());
    if (!matcher.find()) {
      return null;
    }
    try {
      return UUID.fromString(matcher.group(1));
    } catch (IllegalArgumentException ignored) {
      return null;
    }
  }

  private static UUID extractOrganizadorId(Principal principal) {
    if (principal == null) {
      return null;
    }
    String raw =
        principal instanceof JwtAuthenticationToken jwtAuth
            ? jwtAuth.getToken().getSubject()
            : principal.getName();
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException ignored) {
      return null;
    }
  }

  private static AtualizacaoMessage toMessage(AtualizacaoMetrica atualizacao) {
    MetricaJanela j = atualizacao.janela();
    MetricasAcumuladas a = atualizacao.acumulado();
    return new AtualizacaoMessage(
        atualizacao.eventoId(),
        atualizacao.janelaInicio(),
        new JanelaMessage(
            j.janelaInicio(),
            j.visitas(),
            j.ingressosVendidos(),
            j.receita(),
            j.reservasCriadas(),
            j.reservasExpiradas(),
            j.reservasCanceladas(),
            j.pedidosPagos(),
            j.taxaConversao()),
        new AcumuladoMessage(
            a.visitas(),
            a.ingressosVendidos(),
            a.receita(),
            a.reservasCriadas(),
            a.reservasExpiradas(),
            a.reservasCanceladas(),
            a.pedidosPagos(),
            a.taxaConversao(),
            a.ocupacaoSetores().stream().map(WebSocketMetricaBroadcaster::toSetor).toList()));
  }

  private static SetorMessage toSetor(OcupacaoSetor setor) {
    return new SetorMessage(
        setor.setorId(),
        setor.nome(),
        setor.capacidade(),
        setor.lugaresVendidos(),
        setor.taxaOcupacao());
  }

  record AtualizacaoMessage(
      UUID eventoId, Instant janelaInicio, JanelaMessage janela, AcumuladoMessage acumulado) {}

  record JanelaMessage(
      Instant janelaInicio,
      int visitas,
      int ingressosVendidos,
      BigDecimal receita,
      int reservasCriadas,
      int reservasExpiradas,
      int reservasCanceladas,
      int pedidosPagos,
      BigDecimal taxaConversao) {}

  record AcumuladoMessage(
      int visitas,
      int ingressosVendidos,
      BigDecimal receita,
      int reservasCriadas,
      int reservasExpiradas,
      int reservasCanceladas,
      int pedidosPagos,
      BigDecimal taxaConversao,
      List<SetorMessage> ocupacaoSetores) {}

  record SetorMessage(
      UUID setorId, String nome, int capacidade, int lugaresVendidos, BigDecimal taxaOcupacao) {}
}
