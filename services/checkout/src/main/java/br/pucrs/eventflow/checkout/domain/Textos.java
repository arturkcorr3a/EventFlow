package br.pucrs.eventflow.checkout.domain;

/** Validation of the text fields of the order records. */
final class Textos {

  private Textos() {}

  static void requireText(String value, String field) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(field + " is required");
    }
  }
}
