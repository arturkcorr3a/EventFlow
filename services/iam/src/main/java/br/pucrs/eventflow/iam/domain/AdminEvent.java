package br.pucrs.eventflow.iam.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * An administrative change made through the identity provider's administration API or console.
 *
 * @param id id of the event in the identity provider, unique among its admin events
 * @param time when it happened
 * @param operationType {@code CREATE}, {@code UPDATE}, {@code DELETE} or {@code ACTION}
 * @param resourceType kind of resource changed, such as {@code USER} or {@code REALM_ROLE_MAPPING}
 * @param resourcePath path of the resource, such as {@code users/<id>/role-mappings/realm}
 * @param roleNames names of the roles in the representation sent, for role mappings; else empty
 * @param representationEnabled the {@code enabled} flag of the user representation sent, or null
 * @param authorId account that made the change (an administrator or a service account), or null
 * @param ipAddress address the change came from, as the provider saw it
 * @param details further attributes, such as {@code previous_enabled} and {@code updated_enabled}
 */
public record AdminEvent(
    String id,
    Instant time,
    String operationType,
    String resourceType,
    String resourcePath,
    List<String> roleNames,
    Boolean representationEnabled,
    String authorId,
    String ipAddress,
    Map<String, String> details) {

  /** Requires id and time; collections are copied and never null. */
  public AdminEvent {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(time, "time");
    roleNames = roleNames == null ? List.of() : List.copyOf(roleNames);
    details = details == null ? Map.of() : Map.copyOf(details);
  }
}
