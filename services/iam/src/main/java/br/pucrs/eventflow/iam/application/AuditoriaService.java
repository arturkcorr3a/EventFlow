package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.AdminEvent;
import br.pucrs.eventflow.iam.domain.AuditoriaCredencial;
import br.pucrs.eventflow.iam.domain.UserEvent;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Credential audit trail: imports the events of the identity provider and searches the records
 * (design D1 and D3 of US-17).
 */
@Service
public class AuditoriaService {

  /** Events asked of the provider per call. */
  static final int BATCH_SIZE = 100;

  /**
   * Calls per feed in one import; beyond that the cursor moves to what was read and the next import
   * goes on from there, so one import never runs unbounded.
   */
  static final int MAX_BATCHES = 50;

  /** Largest page the search returns. */
  public static final int MAX_PAGE_SIZE = 100;

  private static final Logger LOG = LoggerFactory.getLogger(AuditoriaService.class);

  private final IdentityEventSource source;
  private final AuditoriaRepository repository;

  /** Creates the use case over the events of the provider and the audit storage. */
  public AuditoriaService(IdentityEventSource source, AuditoriaRepository repository) {
    this.source = source;
    this.repository = repository;
  }

  /**
   * Imports the events that happened since the cursor of each feed and returns how many records
   * were added.
   *
   * <p>Events are read again from the instant of the cursor (inclusive), so those of the same
   * millisecond are not lost; the records of events already imported are not added again. The
   * cursor moves only after every event read was stored. A feed that fails keeps its cursor and
   * does not stop the other one; the first failure is thrown at the end.
   */
  public int importEvents() {
    int added = 0;
    RuntimeException failure = null;
    try {
      added +=
          importFeed(
              EventFeed.USUARIO, source::userEvents, AuditoriaCredencial::from, UserEvent::time);
    } catch (IdentityProviderUnavailableException e) {
      failure = e;
    }
    try {
      added +=
          importFeed(
              EventFeed.ADMIN, source::adminEvents, AuditoriaCredencial::from, AdminEvent::time);
    } catch (IdentityProviderUnavailableException e) {
      failure = failure == null ? e : failure;
    }
    if (failure != null) {
      throw failure;
    }
    return added;
  }

  /** Records matching the criteria, latest first. */
  public Pagina<RegistroAuditoria> search(AuditoriaFiltro filtro, int page, int size) {
    if (page < 0) {
      throw new IllegalArgumentException("page must not be negative");
    }
    if (size < 1 || size > MAX_PAGE_SIZE) {
      throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE);
    }
    return repository.search(filtro, page, size);
  }

  private <E> int importFeed(
      EventFeed feed,
      Batch<E> batch,
      Function<E, Optional<AuditoriaCredencial>> classify,
      Function<E, Instant> timeOf) {
    Instant from = repository.cursor(feed).orElse(null);
    Instant latest = null;
    int added = 0;
    for (int call = 0; call < MAX_BATCHES; call++) {
      List<E> events = batch.read(from, call * BATCH_SIZE, BATCH_SIZE);
      for (E event : events) {
        Optional<AuditoriaCredencial> registro = classify.apply(event);
        if (registro.isPresent() && repository.append(registro.get())) {
          added++;
        }
        Instant time = timeOf.apply(event);
        latest = latest == null || time.isAfter(latest) ? time : latest;
      }
      if (events.size() < BATCH_SIZE) {
        break;
      }
    }
    if (latest != null) {
      repository.advanceCursor(feed, latest);
    }
    if (added > 0) {
      LOG.info("Imported {} audit records from the {} feed", added, feed);
    }
    return added;
  }

  /** One call to a feed of the provider. */
  @FunctionalInterface
  private interface Batch<E> {
    List<E> read(Instant from, int first, int max);
  }
}
