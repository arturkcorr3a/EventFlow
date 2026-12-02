package br.pucrs.eventflow.telemetria.api;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/** Registers the real-time metric updates WebSocket endpoint (US-42.3). */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
class WebSocketConfig implements WebSocketConfigurer {

  private final WebSocketMetricaBroadcaster broadcaster;

  WebSocketConfig(WebSocketMetricaBroadcaster broadcaster) {
    this.broadcaster = broadcaster;
  }

  @Override
  public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
    registry
        .addHandler(broadcaster, WebSocketMetricaBroadcaster.PATH_PATTERN)
        .setAllowedOrigins("*");
  }
}
