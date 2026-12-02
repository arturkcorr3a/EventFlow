package br.pucrs.eventflow.emissao.domain;

import java.util.Objects;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;

/**
 * The code printed on a ticket ({@code INGRESSO.codigo}, US-35): 12 characters of Crockford's
 * Base32 alphabet, which has no I, L, O or U, grouped as {@code XXXX-XXXX-XXXX}, so that a person
 * can read it out without ambiguity.
 */
public final class CodigoIngresso {

  /** Crockford's Base32 alphabet. */
  static final String ALFABETO = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

  private static final Pattern FORMATO =
      Pattern.compile("^[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$");

  private static final int GROUPS = 3;
  private static final int GROUP_SIZE = 4;

  private CodigoIngresso() {}

  /** A new code drawn from {@code random}; in production, a {@link java.security.SecureRandom}. */
  public static String gerar(RandomGenerator random) {
    Objects.requireNonNull(random, "random");
    StringBuilder codigo = new StringBuilder(GROUPS * (GROUP_SIZE + 1));
    for (int group = 0; group < GROUPS; group++) {
      if (group > 0) {
        codigo.append('-');
      }
      for (int i = 0; i < GROUP_SIZE; i++) {
        codigo.append(ALFABETO.charAt(random.nextInt(ALFABETO.length())));
      }
    }
    return codigo.toString();
  }

  /** Whether {@code codigo} has the format of a ticket code. */
  public static boolean isValido(String codigo) {
    return codigo != null && FORMATO.matcher(codigo).matches();
  }
}
