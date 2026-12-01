package br.pucrs.eventflow.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TokenSessaoTest {

  @Test
  void generatedValuesAreDistinct() {
    Set<String> values = new HashSet<>();
    for (int i = 0; i < 1000; i++) {
      values.add(TokenSessao.generate().value());
    }

    assertThat(values).hasSize(1000);
  }

  @Test
  void generatedValueHas256BitsInUrlSafeBase64() {
    String value = TokenSessao.generate().value();

    assertThat(value).matches("[A-Za-z0-9_-]+");
    assertThat(Base64.getUrlDecoder().decode(value)).hasSize(32);
  }

  @Test
  void hashIsStableSha256Hex() {
    TokenSessao token = new TokenSessao("abc");

    // SHA-256("abc"), from FIPS 180-2.
    assertThat(token.hash())
        .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    assertThat(new TokenSessao("abc").hash()).isEqualTo(token.hash());
  }

  @Test
  void differentValuesHaveDifferentHashes() {
    assertThat(new TokenSessao("abc").hash()).isNotEqualTo(new TokenSessao("abd").hash());
  }

  @Test
  void hashAndTextDoNotContainTheValue() {
    TokenSessao token = TokenSessao.generate();

    assertThat(token.hash()).doesNotContain(token.value());
    assertThat(token.toString()).doesNotContain(token.value()).contains(token.hash());
  }

  @Test
  void blankValueIsRejected() {
    assertThatThrownBy(() -> new TokenSessao(" ")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TokenSessao(null)).isInstanceOf(IllegalArgumentException.class);
  }
}
