package br.pucrs.eventflow.checkout.api;

import br.pucrs.eventflow.checkout.application.IdempotencyClaim;
import br.pucrs.eventflow.checkout.application.IdempotencyKey;
import br.pucrs.eventflow.checkout.application.IdempotencyService;
import br.pucrs.eventflow.checkout.application.IdempotentCompletion;
import br.pucrs.eventflow.checkout.application.StoredResponse;
import java.net.URI;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code Idempotency-Key} at the edge of the purchase routes (US-28, design D1): the role of
 * the "Filtro / Interceptor de Idempotência HTTP" of the C4 model. A route validates the header
 * with {@link IdempotencyKey#of} and hands its use case to {@link #execute}, which claims the key,
 * replays the original response of a repetition or runs the use case once, and releases the key
 * when the use case fails. The use case completes the key inside its own transaction.
 */
@Component
class IdempotentRequests {

  /** Request header with the key. */
  static final String HEADER = "Idempotency-Key";

  /** Response header of a repetition, as in the payment simulator (US-29). */
  static final String REPLAYED = "Idempotent-Replayed";

  private final IdempotencyService service;
  private final JsonMapper json;

  IdempotentRequests(IdempotencyService service, JsonMapper json) {
    this.service = service;
    this.json = json;
  }

  /**
   * Runs a purchase request at most once per key.
   *
   * @param key the validated key of the request
   * @param request the canonical content of the request: the deserialized body plus, when the route
   *     has them, its path parameters. Its JSON hash tells a repetition (same content) from a reuse
   *     of the key (design D3)
   * @param useCase runs the use case, which must call the completion it receives inside the
   *     transaction that stores its effect, and returns its result
   * @param render the successful response for a result; its status and body are what a repetition
   *     receives
   * @param replayLocation the {@code Location} of a repetition, from the stored body; {@code null}
   *     when the route has none
   * @param <R> the result of the use case
   * @return the response of the use case, or the original response with {@code Idempotent-Replayed:
   *     true}
   */
  <R> ResponseEntity<?> execute(
      IdempotencyKey key,
      Object request,
      Function<IdempotentCompletion<R>, R> useCase,
      Function<R, ResponseEntity<?>> render,
      Function<JsonNode, URI> replayLocation) {
    String requestHash = IdempotencyService.hash(json.writeValueAsString(request));
    return switch (service.claim(key, requestHash)) {
      case IdempotencyService.Replay replay -> replay(replay.response(), replayLocation);
      case IdempotencyService.Started started -> run(started.claim(), useCase, render);
    };
  }

  private <R> ResponseEntity<?> run(
      IdempotencyClaim claim,
      Function<IdempotentCompletion<R>, R> useCase,
      Function<R, ResponseEntity<?>> render) {
    AtomicReference<ResponseEntity<?>> response = new AtomicReference<>();
    boolean completed = false;
    try {
      useCase.apply(
          result -> {
            ResponseEntity<?> rendered = render.apply(result);
            service.complete(
                claim,
                new StoredResponse(
                    rendered.getStatusCode().value(), json.writeValueAsString(rendered.getBody())));
            response.set(rendered);
          });
      if (response.get() == null) {
        throw new IllegalStateException("The use case did not complete its idempotency key");
      }
      completed = true;
      return response.get();
    } finally {
      if (!completed) {
        service.release(claim);
      }
    }
  }

  private ResponseEntity<?> replay(StoredResponse stored, Function<JsonNode, URI> replayLocation) {
    ResponseEntity.BodyBuilder builder =
        ResponseEntity.status(stored.status())
            .contentType(MediaType.APPLICATION_JSON)
            .header(REPLAYED, "true");
    if (replayLocation != null) {
      builder.location(replayLocation.apply(json.readTree(stored.body())));
    }
    return builder.body(stored.body());
  }
}
