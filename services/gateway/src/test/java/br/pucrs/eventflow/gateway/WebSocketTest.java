package br.pucrs.eventflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/** Scenario "Conexão WebSocket repassada à Emissão" of the api-gateway spec. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class WebSocketTest {

  private static final String MESSAGE = "pagamento confirmado";

  /** Fake Emissão service: only accepts WebSocket on /ws/pedidos/123 and sends one message. */
  private static final DisposableServer EMISSAO =
      HttpServer.create()
          .port(0)
          .route(
              routes ->
                  routes.ws(
                      "/ws/pedidos/123",
                      (inbound, outbound) -> outbound.sendString(Mono.just(MESSAGE)).then()))
          .bindNow();

  @DynamicPropertySource
  static void pointToFakeEmissao(DynamicPropertyRegistry registry) {
    registry.add("EMISSAO_URL", () -> "http://localhost:" + EMISSAO.port());
  }

  @AfterAll
  static void stopFakeEmissao() {
    EMISSAO.disposeNow();
  }

  @Value("${local.server.port}")
  private int port;

  @Test
  void messageFromEmissaoReachesClientThroughGateway() {
    AtomicReference<String> received = new AtomicReference<>();

    new ReactorNettyWebSocketClient()
        .execute(
            URI.create("ws://localhost:" + port + "/ws/pedidos/123"),
            session ->
                session
                    .receive()
                    .map(WebSocketMessage::getPayloadAsText)
                    .next()
                    .doOnNext(received::set)
                    .then())
        .block(Duration.ofSeconds(10));

    assertThat(received.get()).isEqualTo(MESSAGE);
  }
}
