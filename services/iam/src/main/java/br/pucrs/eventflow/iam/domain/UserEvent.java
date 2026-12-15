package br.pucrs.eventflow.iam.domain;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * An event of a user's own action, as the identity provider recorded it (login, logout, credential
 * update, lockout).
 *
 * @param id id of the event in the identity provider, unique among its events
 * @param time when it happened
 * @param type type of the event in the provider, such as {@code LOGIN} or {@code LOGIN_ERROR}
 * @param userId account the event refers to; null when the provider knows none (unknown e-mail)
 * @param ipAddress address the request came from, as the provider saw it
 * @param error error code of a failed action, or null
 * @param clientId client the action went through, or null
 * @param details further attributes of the event, such as {@code username}
 */
public record UserEvent(
    String id,
    Instant time,
    String type,
    UUID userId,
    String ipAddress,
    String error,
    String clientId,
    Map<String, String> details) {

  /** Requires id, time and type; the details are copied and never null. */
  public UserEvent {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(time, "time");
    Objects.requireNonNull(type, "type");
    details = details == null ? Map.of() : Map.copyOf(details);
  }
}
