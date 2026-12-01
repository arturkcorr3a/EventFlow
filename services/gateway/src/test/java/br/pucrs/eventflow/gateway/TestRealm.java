package br.pucrs.eventflow.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Plays the Keycloak realm in the gateway tests: one RSA key, its JWKS served by a fake server and
 * tokens signed with it. Started once for the whole test run.
 */
final class TestRealm {

  static final String ISSUER = "http://localhost:8180/realms/eventflow";

  private static final RSAKey KEY = generateKey();
  private static final WireMockServer JWKS = startJwksServer();

  private TestRealm() {}

  /** Points the gateway to the JWKS of this realm. */
  static void register(DynamicPropertyRegistry registry) {
    registry.add("KEYCLOAK_ISSUER_URI", () -> ISSUER);
    registry.add("KEYCLOAK_JWK_SET_URI", () -> JWKS.baseUrl() + "/certs");
  }

  /** A valid access token of the realm with the given roles. */
  static String token(String... roles) {
    return signWith(claims(roles).build(), KEY);
  }

  /** Claims of a valid access token, to be changed by the test. */
  static JWTClaimsSet.Builder claims(String... roles) {
    Instant now = Instant.now();
    return new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .subject(UUID.randomUUID().toString())
        .issueTime(Date.from(now))
        .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))))
        .claim("realm_access", Map.of("roles", List.of(roles)));
  }

  /** Signs with the realm key. */
  static String sign(JWTClaimsSet claims) {
    return signWith(claims, KEY);
  }

  /** Signs with another key that has the same key id, so only the signature tells them apart. */
  static String signWithAnotherKey(JWTClaimsSet claims) {
    return signWith(claims, generateKey());
  }

  private static String signWith(JWTClaimsSet claims, RSAKey key) {
    try {
      SignedJWT jwt =
          new SignedJWT(
              new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
      jwt.sign(new RSASSASigner(key));
      return jwt.serialize();
    } catch (JOSEException error) {
      throw new IllegalStateException(error);
    }
  }

  private static RSAKey generateKey() {
    try {
      return new RSAKeyGenerator(2048).keyID("realm-key").generate();
    } catch (JOSEException error) {
      throw new IllegalStateException(error);
    }
  }

  private static WireMockServer startJwksServer() {
    WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
    server.start();
    server.stubFor(
        get(urlEqualTo("/certs"))
            .willReturn(
                aResponse()
                    .withHeader("Content-Type", "application/json")
                    .withBody(new JWKSet(KEY.toPublicJWK()).toString())));
    return server;
  }
}
