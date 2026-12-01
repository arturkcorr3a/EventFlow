package br.pucrs.eventflow.iam.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.iam.domain.Sessao;
import br.pucrs.eventflow.iam.domain.TokenSessao;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

/** The session storage against a real Redis, without starting the service. */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class RedisSessaoRepositoryIT {

  private static final String SUB = "f3b1c3d2-0000-4000-8000-000000000001";

  @Container
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:8.10-alpine")).withExposedPorts(6379);

  private static LettuceConnectionFactory connections;
  private static StringRedisTemplate redis;
  private static RedisSessaoRepository repository;

  @BeforeAll
  static void connect() {
    connections =
        new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
    connections.afterPropertiesSet();
    connections.start();
    redis = new StringRedisTemplate(connections);
    repository = new RedisSessaoRepository(redis, JsonMapper.builder().build());
  }

  @AfterAll
  static void disconnect() {
    connections.destroy();
  }

  @BeforeEach
  void flush() {
    redis.getConnectionFactory().getConnection().serverCommands().flushAll();
  }

  @Test
  void savedSessionHasPositiveTimeToLiveNotAboveTheValidity() {
    TokenSessao token = TokenSessao.generate();

    repository.save(token, sessao("refresh-1", Duration.ofMinutes(30)));

    Long ttl = redis.getExpire("iam:refresh:" + token.hash());
    assertThat(ttl).isPositive().isLessThanOrEqualTo(Duration.ofMinutes(30).toSeconds());
  }

  @Test
  void storageHoldsTheHashOfTheTokenNeverItsValue() {
    TokenSessao token = TokenSessao.generate();

    repository.save(token, sessao("refresh-1", Duration.ofMinutes(30)));

    assertThat(redis.keys("*")).containsExactly("iam:refresh:" + token.hash());
    assertThat(redis.opsForValue().get("iam:refresh:" + token.hash()))
        .doesNotContain(token.value())
        .contains("refresh-1")
        .contains(SUB);
  }

  @Test
  void takeReturnsTheSessionOnceWithItsRemainingValidity() {
    TokenSessao token = TokenSessao.generate();
    repository.save(token, sessao("refresh-1", Duration.ofMinutes(30)));

    Optional<Sessao> first = repository.take(token);
    Optional<Sessao> second = repository.take(token);

    assertThat(first).isPresent();
    assertThat(first.get().refreshToken()).isEqualTo("refresh-1");
    assertThat(first.get().sub()).isEqualTo(SUB);
    assertThat(first.get().validade()).isPositive().isLessThanOrEqualTo(Duration.ofMinutes(30));
    assertThat(second).isEmpty();
    assertThat(redis.hasKey("iam:refresh:" + token.hash())).isFalse();
  }

  @Test
  void takeOfUnknownTokenIsEmpty() {
    assertThat(repository.take(TokenSessao.generate())).isEmpty();
  }

  @Test
  void saveIfAbsentDoesNotOverwrite() {
    TokenSessao token = TokenSessao.generate();
    repository.save(token, sessao("refresh-1", Duration.ofMinutes(30)));

    boolean stored = repository.saveIfAbsent(token, sessao("refresh-2", Duration.ofMinutes(30)));

    assertThat(stored).isFalse();
    assertThat(repository.take(token).orElseThrow().refreshToken()).isEqualTo("refresh-1");
  }

  @Test
  void saveIfAbsentStoresWhenThereIsNoSession() {
    TokenSessao token = TokenSessao.generate();

    boolean stored = repository.saveIfAbsent(token, sessao("refresh-1", Duration.ofMinutes(5)));

    assertThat(stored).isTrue();
    assertThat(redis.getExpire("iam:refresh:" + token.hash())).isPositive();
  }

  @Test
  void expiredSessionIsGone() throws InterruptedException {
    TokenSessao token = TokenSessao.generate();
    repository.save(token, sessao("refresh-1", Duration.ofMillis(200)));

    Thread.sleep(400);

    assertThat(repository.take(token)).isEmpty();
  }

  private static Sessao sessao(String refreshToken, Duration validade) {
    return new Sessao(refreshToken, SUB, validade);
  }
}
