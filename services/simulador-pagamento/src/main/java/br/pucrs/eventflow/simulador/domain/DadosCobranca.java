package br.pucrs.eventflow.simulador.domain;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Validated fields of a charge request.
 *
 * @param referencia identifier of the payment on the caller side, echoed in the webhook
 * @param valor amount, greater than zero with at most two decimal places
 * @param numeroCartao card number, 12 to 19 digits
 * @param urlRetorno absolute http or https URL that receives the webhook
 */
public record DadosCobranca(
    String referencia, BigDecimal valor, String numeroCartao, URI urlRetorno) {

  private static final int REFERENCIA_MAXIMA = 100;
  private static final Pattern NUMERO_CARTAO = Pattern.compile("\\d{12,19}");

  /**
   * Validates the raw fields of a request.
   *
   * @throws CobrancaInvalidaException naming every invalid field
   */
  public static DadosCobranca validar(
      String referencia, BigDecimal valor, String numeroCartao, String urlRetorno) {
    List<String> invalidos = new ArrayList<>();
    if (referencia == null || referencia.isBlank() || referencia.length() > REFERENCIA_MAXIMA) {
      invalidos.add("referencia");
    }
    if (valor == null || valor.signum() <= 0 || valor.stripTrailingZeros().scale() > 2) {
      invalidos.add("valor");
    }
    if (numeroCartao == null || !NUMERO_CARTAO.matcher(numeroCartao).matches()) {
      invalidos.add("numeroCartao");
    }
    URI uri = urlDeRetorno(urlRetorno);
    if (uri == null) {
      invalidos.add("urlRetorno");
    }
    if (!invalidos.isEmpty()) {
      throw new CobrancaInvalidaException(invalidos);
    }
    return new DadosCobranca(referencia, valor, numeroCartao, uri);
  }

  /** Last four digits of the card, the only part kept by the simulator. */
  public String cartaoFinal() {
    return numeroCartao.substring(numeroCartao.length() - 4);
  }

  /**
   * SHA-256 of the normalized fields, used to tell a repeated request from a different one with the
   * same {@code Idempotency-Key}. Amounts that differ only in trailing zeros are equal.
   */
  public String hash() {
    String canonico =
        String.join(
            "\n",
            referencia,
            valor.stripTrailingZeros().toPlainString(),
            numeroCartao,
            urlRetorno.toString());
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(canonico.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }

  private static URI urlDeRetorno(String valor) {
    if (valor == null || valor.isBlank()) {
      return null;
    }
    try {
      URI uri = new URI(valor);
      String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
      boolean http = scheme.equals("http") || scheme.equals("https");
      return uri.isAbsolute() && http && uri.getHost() != null ? uri : null;
    } catch (URISyntaxException e) {
      return null;
    }
  }
}
