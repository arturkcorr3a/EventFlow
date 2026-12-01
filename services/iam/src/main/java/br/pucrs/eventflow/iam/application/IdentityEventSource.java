package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.AdminEvent;
import br.pucrs.eventflow.iam.domain.UserEvent;
import java.time.Instant;
import java.util.List;

/**
 * Events recorded by the identity provider (outbound port), oldest first.
 *
 * <p>Both methods return the events that happened at or after {@code from} (every event the
 * provider still keeps, when null), skipping the first {@code first} and returning at most {@code
 * max}. They throw {@link IdentityProviderUnavailableException} when the provider cannot be reached
 * or refuses the call.
 */
public interface IdentityEventSource {

  /** Events of the users' own actions. */
  List<UserEvent> userEvents(Instant from, int first, int max);

  /** Changes made through the administration API or console. */
  List<AdminEvent> adminEvents(Instant from, int first, int max);
}
