package br.pucrs.eventflow.emissao;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Deliberate integration test failure to validate the CI pipeline (never merged). */
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class BrokenIT {

  @Test
  void fails() {
    assertThat(1 + 1).isEqualTo(3);
  }
}
