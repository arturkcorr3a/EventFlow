package br.pucrs.eventflow.checkout;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Deliberate unit test failure to validate the CI pipeline (never merged). */
class BrokenUnitTest {

  @Test
  void fails() {
    assertThat(1 + 1).isEqualTo(3);
  }
}
