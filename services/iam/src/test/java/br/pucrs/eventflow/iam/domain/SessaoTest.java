package br.pucrs.eventflow.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class SessaoTest {

  private static final String SUB = "f3b1c3d2-0000-4000-8000-000000000001";

  @Test
  void keepsTheGivenData() {
    Sessao sessao = new Sessao("refresh-1", SUB, Duration.ofMinutes(30));

    assertThat(sessao.refreshToken()).isEqualTo("refresh-1");
    assertThat(sessao.sub()).isEqualTo(SUB);
    assertThat(sessao.validade()).isEqualTo(Duration.ofMinutes(30));
  }

  @Test
  void validityMustBePositive() {
    assertThatThrownBy(() -> new Sessao("refresh-1", SUB, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sessao("refresh-1", SUB, Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sessao("refresh-1", SUB, null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void refreshTokenAndSubAreRequired() {
    Duration validade = Duration.ofMinutes(30);

    assertThatThrownBy(() -> new Sessao(" ", SUB, validade))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sessao("refresh-1", null, validade))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void textDoesNotContainTheRefreshToken() {
    Sessao sessao = new Sessao("secret-refresh", SUB, Duration.ofMinutes(30));

    assertThat(sessao.toString()).doesNotContain("secret-refresh").contains(SUB);
  }
}
