package br.pucrs.eventflow.checkout.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The {@code Idempotency-Key} of the purchase routes (US-28; docs/modelo-dados-conceitual.md,
 * section 9.3). A request first {@linkplain #claim claims} its key in a transaction of its own,
 * committed before the use case runs, so that a concurrent request sees it. The use case then
 * {@linkplain #complete completes} the key inside the transaction that stores its effect; when it
 * fails, the key is {@linkplain #release released} so that a new attempt runs again.
 */
@Service
public class IdempotencyService {

  /** Claim attempts when the row changes between the insert and the read. */
  static final int MAX_ATTEMPTS = 3;

  private static final Logger LOG = LoggerFactory.getLogger(IdempotencyService.class);

  private final IdempotencyKeyRepository keys;
  private final TransactionOperations newTransaction;
  private final Clock clock;
  private final IdempotencySettings settings;

  /** Creates the service; claims and releases run in transactions of their own. */
  @Autowired
  public IdempotencyService(
      IdempotencyKeyRepository keys,
      PlatformTransactionManager transactionManager,
      Clock clock,
      IdempotencySettings settings) {
    this(keys, requiresNew(transactionManager), clock, settings);
  }

  IdempotencyService(
      IdempotencyKeyRepository keys,
      TransactionOperations newTransaction,
      Clock clock,
      IdempotencySettings settings) {
    this.keys = keys;
    this.newTransaction = newTransaction;
    this.clock = clock;
    this.settings = settings;
  }

  /** SHA-256, in hex, of the canonical form of a request (design D3). */
  public static String hash(String canonicalRequest) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of()
          .formatHex(digest.digest(canonicalRequest.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }

  /**
   * Claims a key for a request, in a transaction of its own (design D4).
   *
   * @return {@link Started} when the request must run, {@link Replay} when the key was completed
   *     with the same request
   * @throws IdempotencyKeyException {@code REUSED} when the key holds another request, {@code
   *     IN_PROGRESS} when the same request is still running
   */
  public Claim claim(IdempotencyKey key, String requestHash) {
    for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
      Optional<Claim> claim = newTransaction.execute(status -> tryClaim(key, requestHash));
      if (claim != null && claim.isPresent()) {
        return claim.get();
      }
    }
    // The row kept changing under us: another request is working on the key.
    throw new IdempotencyKeyException(IdempotencyKeyException.Reason.IN_PROGRESS);
  }

  /**
   * Completes a claimed key with its response, inside the caller's transaction (design D5).
   *
   * @throws IllegalStateException when the key was taken over by another request (design D8); the
   *     caller's transaction must roll back
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public void complete(IdempotencyClaim claim, StoredResponse response) {
    if (!keys.complete(claim.key(), claim.claimedAt(), response)) {
      throw new IllegalStateException(
          "Idempotency key of "
              + claim.key().operacao()
              + " was taken over by another request before completion");
    }
  }

  /**
   * Releases a claimed key whose request failed, so that a new attempt runs again (design D7). A
   * failure here is only logged: the key then expires or is taken over after the processing
   * timeout.
   */
  public void release(IdempotencyClaim claim) {
    try {
      newTransaction.executeWithoutResult(status -> keys.release(claim.key(), claim.claimedAt()));
    } catch (RuntimeException e) {
      LOG.warn(
          "Idempotency key of {} not released, it stays in processing: {}",
          claim.key().operacao(),
          e.toString());
    }
  }

  /**
   * Deletes the expired keys (design D9).
   *
   * @return how many keys were deleted
   */
  @Transactional
  public int purgeExpired() {
    return keys.deleteExpired(now());
  }

  private Optional<Claim> tryClaim(IdempotencyKey key, String requestHash) {
    Instant now = now();
    Instant expiraEm = now.plus(settings.ttl());
    if (keys.insertIfAbsent(key, requestHash, now, expiraEm)) {
      return started(key, now);
    }
    Optional<IdempotencyKeyRepository.StoredKey> found = keys.find(key);
    if (found.isEmpty()) {
      // Released between the insert and the read: try again.
      return Optional.empty();
    }
    IdempotencyKeyRepository.StoredKey stored = found.get();
    if (!stored.expiraEm().isAfter(now)) {
      return restart(key, stored, requestHash, now, expiraEm);
    }
    if (!stored.requestHash().equals(requestHash)) {
      throw new IdempotencyKeyException(IdempotencyKeyException.Reason.REUSED);
    }
    if (stored.completed()) {
      return Optional.of(new Replay(stored.response()));
    }
    if (stored.criadaEm().plus(settings.processingTimeout()).isAfter(now)) {
      throw new IdempotencyKeyException(IdempotencyKeyException.Reason.IN_PROGRESS);
    }
    LOG.warn(
        "Idempotency key of {} stuck in processing since {}, taking it over",
        key.operacao(),
        stored.criadaEm());
    return restart(key, stored, requestHash, now, expiraEm);
  }

  private Optional<Claim> restart(
      IdempotencyKey key,
      IdempotencyKeyRepository.StoredKey stored,
      String requestHash,
      Instant now,
      Instant expiraEm) {
    if (keys.restart(key, stored.criadaEm(), requestHash, now, expiraEm)) {
      return started(key, now);
    }
    // Another request took it over first: read it again.
    return Optional.empty();
  }

  private static Optional<Claim> started(IdempotencyKey key, Instant now) {
    return Optional.of(new Started(new IdempotencyClaim(key, now)));
  }

  /** Truncated to the precision of PostgreSQL timestamps, so that the claim mark compares equal. */
  private Instant now() {
    return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
  }

  private static TransactionOperations requiresNew(PlatformTransactionManager transactionManager) {
    TransactionTemplate template = new TransactionTemplate(transactionManager);
    template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    return template;
  }

  /** Outcome of {@link #claim}. */
  public sealed interface Claim permits Started, Replay {}

  /**
   * The key now belongs to the request, which must run.
   *
   * @param claim what to complete or release afterwards
   */
  public record Started(IdempotencyClaim claim) implements Claim {}

  /**
   * The key was completed with the same request; its response is returned again.
   *
   * @param response the original response
   */
  public record Replay(StoredResponse response) implements Claim {}
}
