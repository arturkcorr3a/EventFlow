package br.pucrs.eventflow.iam.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Brazilian company registry number (CNPJ), always held as its 14 characters without mask, in upper
 * case (design D2 of US-15).
 *
 * <p>Accepts both the numeric CNPJ and the alphanumeric one issued by the Receita Federal since
 * July 2026: 12 letters or digits followed by 2 check digits. Each check digit is the modulo 11 of
 * the weighted sum of the characters before it, where a character is worth its ASCII code minus 48
 * (so a digit is worth itself).
 */
public record Cnpj(String value) {

  private static final Pattern FORMAT = Pattern.compile("[0-9A-Z]{12}[0-9]{2}");
  private static final Pattern MASK = Pattern.compile("[.\\-/\\s]");
  private static final int[] FIRST_WEIGHTS = {5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2};
  private static final int[] SECOND_WEIGHTS = {6, 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2};

  /** Requires a valid CNPJ already without mask; use {@link #parse(String)} for user input. */
  public Cnpj {
    if (value == null || !FORMAT.matcher(value).matches()) {
      throw new CnpjInvalidoException("CNPJ must have 12 letters or digits and 2 check digits");
    }
    if (value.chars().allMatch(c -> c == value.charAt(0))) {
      throw new CnpjInvalidoException("CNPJ must not repeat a single character");
    }
    if (!value.substring(12).equals(checkDigits(value.substring(0, 12)))) {
      throw new CnpjInvalidoException("CNPJ check digits do not match");
    }
  }

  /** The CNPJ typed by a person: dots, slash, hyphen and spaces are dropped, letters uppercased. */
  public static Cnpj parse(String input) {
    if (input == null) {
      throw new CnpjInvalidoException("CNPJ is missing");
    }
    return new Cnpj(MASK.matcher(input).replaceAll("").toUpperCase(Locale.ROOT));
  }

  /** The two check digits of the first 12 characters. */
  static String checkDigits(String base) {
    int first = checkDigit(base, FIRST_WEIGHTS);
    int second = checkDigit(base + first, SECOND_WEIGHTS);
    return "" + first + second;
  }

  private static int checkDigit(String characters, int[] weights) {
    int sum = 0;
    for (int i = 0; i < weights.length; i++) {
      sum += (characters.charAt(i) - '0') * weights[i];
    }
    int remainder = sum % 11;
    return remainder < 2 ? 0 : 11 - remainder;
  }
}
