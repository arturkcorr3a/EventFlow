package br.pucrs.eventflow.emissao.document;

import br.pucrs.eventflow.emissao.application.TicketTokenSigner;
import br.pucrs.eventflow.emissao.domain.ClaimsIngresso;
import br.pucrs.eventflow.emissao.domain.CodigoIngresso;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The token of a ticket's QR Code as a compact JWS signed with HMAC-SHA256 (US-35, design D2):
 * header {@code {"alg":"HS256","kid":"ingresso-v1"}}, claims {@code sub} (ticket), {@code cod}
 * (code), {@code evt} (event) and {@code iat} (instant of issue, in seconds).
 *
 * <p>HMAC has no randomness, so the same claims give the same token. Verification accepts only
 * HS256 with the known key id and a valid signature; anything else is rejected without exposing its
 * content. The key never appears in messages or logs.
 */
@Component
class JwsTicketTokenSigner implements TicketTokenSigner {

  /** The key id in the header, which leaves room for a key rotation. */
  static final String KEY_ID = "ingresso-v1";

  /** Minimum key size of HS256. */
  static final int MIN_KEY_BYTES = 32;

  private static final String CODIGO = "cod";
  private static final String EVENTO = "evt";

  private final MACSigner signer;
  private final MACVerifier verifier;

  JwsTicketTokenSigner(@Value("${emissao.ingresso.token-secret}") String secret) {
    byte[] key = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
    if (key.length < MIN_KEY_BYTES) {
      throw new IllegalStateException(
          "INGRESSO_TOKEN_SECRET must have at least " + MIN_KEY_BYTES + " bytes");
    }
    try {
      this.signer = new MACSigner(key);
      this.verifier = new MACVerifier(key);
    } catch (JOSEException e) {
      throw new IllegalStateException("INGRESSO_TOKEN_SECRET is not a valid HS256 key", e);
    }
  }

  @Override
  public String sign(ClaimsIngresso claims) {
    JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(KEY_ID).build();
    JWTClaimsSet content =
        new JWTClaimsSet.Builder()
            .subject(claims.ingressoId().toString())
            .claim(CODIGO, claims.codigo())
            .claim(EVENTO, claims.eventoId().toString())
            .issueTime(Date.from(claims.emitidoEm()))
            .build();
    SignedJWT token = new SignedJWT(header, content);
    try {
      token.sign(signer);
    } catch (JOSEException e) {
      throw new IllegalStateException("Could not sign the ticket token", e);
    }
    return token.serialize();
  }

  @Override
  public Optional<ClaimsIngresso> verify(String token) {
    if (token == null) {
      return Optional.empty();
    }
    try {
      SignedJWT jws = SignedJWT.parse(token);
      JWSHeader header = jws.getHeader();
      if (!JWSAlgorithm.HS256.equals(header.getAlgorithm())
          || !KEY_ID.equals(header.getKeyID())
          || !jws.verify(verifier)) {
        return Optional.empty();
      }
      return claimsOf(jws.getJWTClaimsSet());
    } catch (ParseException | JOSEException | IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  private static Optional<ClaimsIngresso> claimsOf(JWTClaimsSet content) throws ParseException {
    String codigo = content.getStringClaim(CODIGO);
    String evento = content.getStringClaim(EVENTO);
    Date emitidoEm = content.getIssueTime();
    if (content.getSubject() == null
        || evento == null
        || emitidoEm == null
        || !CodigoIngresso.isValido(codigo)) {
      return Optional.empty();
    }
    return Optional.of(
        new ClaimsIngresso(
            UUID.fromString(content.getSubject()),
            codigo,
            UUID.fromString(evento),
            emitidoEm.toInstant()));
  }
}
