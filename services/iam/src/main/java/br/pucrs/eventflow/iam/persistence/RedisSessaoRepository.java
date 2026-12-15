package br.pucrs.eventflow.iam.persistence;

import br.pucrs.eventflow.iam.application.SessaoRepository;
import br.pucrs.eventflow.iam.domain.Sessao;
import br.pucrs.eventflow.iam.domain.TokenSessao;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sessions in Redis under {@code iam:refresh:<hash of the token>}, with the session's validity as
 * time to live (data model §10). The value is JSON with the refresh token and the {@code sub}.
 */
@Repository
class RedisSessaoRepository implements SessaoRepository {

  static final String KEY_PREFIX = "iam:refresh:";

  /** GET, PTTL and DEL in one atomic step: only one caller gets a given session. */
  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> TAKE =
      RedisScript.of(
          """
          local value = redis.call('GET', KEYS[1])
          if not value then return nil end
          local ttl = redis.call('PTTL', KEYS[1])
          redis.call('DEL', KEYS[1])
          return {value, tostring(ttl)}
          """,
          List.class);

  private final StringRedisTemplate redis;
  private final JsonMapper json;

  RedisSessaoRepository(StringRedisTemplate redis, JsonMapper json) {
    this.redis = redis;
    this.json = json;
  }

  @Override
  public void save(TokenSessao token, Sessao sessao) {
    redis.opsForValue().set(key(token), toJson(sessao), sessao.validade());
  }

  @Override
  public boolean saveIfAbsent(TokenSessao token, Sessao sessao) {
    return Boolean.TRUE.equals(
        redis.opsForValue().setIfAbsent(key(token), toJson(sessao), sessao.validade()));
  }

  @Override
  public Optional<Sessao> take(TokenSessao token) {
    List<?> result = redis.execute(TAKE, List.of(key(token)));
    if (result == null || result.size() != 2) {
      return Optional.empty();
    }
    long ttlMillis = Long.parseLong(result.get(1).toString());
    if (ttlMillis <= 0) {
      // Expired between the two calls, or stored without a time to live (never by this class).
      return Optional.empty();
    }
    Value value = json.readValue(result.get(0).toString(), Value.class);
    return Optional.of(new Sessao(value.refreshToken(), value.sub(), Duration.ofMillis(ttlMillis)));
  }

  static String key(TokenSessao token) {
    return KEY_PREFIX + token.hash();
  }

  private String toJson(Sessao sessao) {
    return json.writeValueAsString(new Value(sessao.refreshToken(), sessao.sub()));
  }

  /** What is stored under the key; the validity is the key's time to live. */
  record Value(String refreshToken, String sub) {}
}
