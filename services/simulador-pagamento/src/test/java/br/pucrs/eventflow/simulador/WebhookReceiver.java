package br.pucrs.eventflow.simulador;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Local HTTP server that stands for the Checkout webhook controller in the tests. Each test takes
 * its own path from {@link #newEndpoint}, programs the statuses to answer and reads what arrived.
 */
public final class WebhookReceiver implements AutoCloseable {

  private final HttpServer server;
  private final Map<String, Deque<Integer>> statuses = new ConcurrentHashMap<>();
  private final Map<String, Long> delaysMs = new ConcurrentHashMap<>();
  private final List<Received> received = new CopyOnWriteArrayList<>();

  /** One request that reached the receiver. */
  public record Received(
      String path, String webhookId, String attempt, String signature, String body, Instant at) {}

  /** Starts the server on a free port of localhost. */
  public WebhookReceiver() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String path = exchange.getRequestURI().getPath();
          String body;
          try (InputStream in = exchange.getRequestBody()) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
          }
          received.add(
              new Received(
                  path,
                  exchange.getRequestHeaders().getFirst("X-Webhook-Id"),
                  exchange.getRequestHeaders().getFirst("X-Webhook-Tentativa"),
                  exchange.getRequestHeaders().getFirst("X-Webhook-Assinatura"),
                  body,
                  Instant.now()));
          long delay = delaysMs.getOrDefault(path, 0L);
          if (delay > 0) {
            try {
              Thread.sleep(delay);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          }
          Deque<Integer> queue = statuses.get(path);
          Integer status = queue == null ? null : queue.pollFirst();
          exchange.sendResponseHeaders(status == null ? 200 : status, -1);
          exchange.close();
        });
    server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
    server.start();
  }

  /**
   * A new callback URL; it answers the given statuses in order, then 200.
   *
   * @param statusesInOrder statuses of the first deliveries
   */
  public URI newEndpoint(Integer... statusesInOrder) {
    String path = "/hook/" + UUID.randomUUID();
    statuses.put(path, new ArrayDeque<>(List.of(statusesInOrder)));
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
  }

  /** Makes an endpoint take this long to answer. */
  public void delay(URI endpoint, long millis) {
    delaysMs.put(endpoint.getPath(), millis);
  }

  /** Requests received by an endpoint, in arrival order. */
  public List<Received> receivedBy(URI endpoint) {
    return received.stream().filter(r -> r.path().equals(endpoint.getPath())).toList();
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
