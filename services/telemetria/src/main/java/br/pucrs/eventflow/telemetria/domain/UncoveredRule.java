package br.pucrs.eventflow.telemetria.domain;

/** Untested domain code to push coverage below the minimum (never merged). */
public final class UncoveredRule {
  private UncoveredRule() {}

  /**
   * Returns the sign of a number.
   *
   * @param value any number
   * @return 1, -1 or 0
   */
  public static int sign(int value) {
    if (value > 0) {
      return 1;
    }
    if (value < 0) {
      return -1;
    }
    return 0;
  }
}
