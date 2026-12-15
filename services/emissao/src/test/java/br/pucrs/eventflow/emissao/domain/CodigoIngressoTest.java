package br.pucrs.eventflow.emissao.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Requirement "Código do ingresso" of the ingresso-pdf spec. */
class CodigoIngressoTest {

  private static final String FORMAT =
      "^[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$";

  @Test
  void codeHasTheFormat() {
    String codigo = CodigoIngresso.gerar(new SecureRandom());

    assertThat(codigo).matches(FORMAT);
    assertThat(CodigoIngresso.isValido(codigo)).isTrue();
  }

  @Test
  void tenThousandCodesDoNotRepeat() {
    SecureRandom random = new SecureRandom();
    Set<String> codigos = new HashSet<>();

    for (int i = 0; i < 10_000; i++) {
      codigos.add(CodigoIngresso.gerar(random));
    }

    assertThat(codigos).hasSize(10_000).allMatch(codigo -> codigo.matches(FORMAT));
  }

  @Test
  void theSameSequenceGivesTheSameCode() {
    assertThat(CodigoIngresso.gerar(new Random(42)))
        .isEqualTo(CodigoIngresso.gerar(new Random(42)));
  }

  @Test
  void ambiguousLettersAreNotInTheAlphabet() {
    assertThat(CodigoIngresso.ALFABETO).hasSize(32).doesNotContain("I", "L", "O", "U");
  }

  @Test
  void textOutOfFormatIsNotCode() {
    assertThat(CodigoIngresso.isValido(null)).isFalse();
    assertThat(CodigoIngresso.isValido("7K3M-Q9TB-2XH")).isFalse();
    assertThat(CodigoIngresso.isValido("7K3MQ9TB2XHR")).isFalse();
    assertThat(CodigoIngresso.isValido("7K3M-Q9TB-2XHO")).isFalse();
    assertThat(CodigoIngresso.isValido("7k3m-q9tb-2xhr")).isFalse();
    assertThat(CodigoIngresso.isValido("7K3M-Q9TB-2XHR")).isTrue();
  }

  @Test
  void generatorIsRequired() {
    assertThatThrownBy(() -> CodigoIngresso.gerar(null)).isInstanceOf(NullPointerException.class);
  }
}
