package br.pucrs.eventflow.iam.api;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.application.InvalidSessionException;
import br.pucrs.eventflow.iam.application.SessaoService;
import br.pucrs.eventflow.iam.application.SessaoTokens;
import br.pucrs.eventflow.iam.domain.TokenSessao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Session of the SPA: started from the code of the PKCE login, renewed and ended through the
 * session cookie, never through a bearer token (the access token may already have expired).
 */
@RestController
@RequestMapping(SessaoCookie.PATH)
class SessaoController {

  private static final Logger LOG = LoggerFactory.getLogger(SessaoController.class);

  private final SessaoService sessaoService;
  private final SessaoCookie cookie;

  SessaoController(SessaoService sessaoService, SessaoCookie cookie) {
    this.sessaoService = sessaoService;
    this.cookie = cookie;
  }

  /** Redeems the authorization code; the provider's refresh token stays in the IAM. */
  @PostMapping
  ResponseEntity<Object> start(@RequestBody(required = false) StartRequest request) {
    if (request == null
        || isBlank(request.code())
        || isBlank(request.codeVerifier())
        || isBlank(request.redirectUri())) {
      return problem(HttpStatus.BAD_REQUEST, "code, codeVerifier and redirectUri are required");
    }
    return withSession(
        sessaoService.start(request.code(), request.codeVerifier(), request.redirectUri()));
  }

  /** Gives a new access token and replaces the session token, which stops being valid. */
  @PostMapping("/renovacao")
  ResponseEntity<Object> renew(
      @CookieValue(name = SessaoCookie.NAME, required = false) String value) {
    if (isBlank(value)) {
      return invalidSession(new InvalidSessionException("No session cookie"));
    }
    try {
      return withSession(sessaoService.renew(new TokenSessao(value)));
    } catch (InvalidSessionException e) {
      return invalidSession(e);
    }
  }

  /** Logout: revokes the session, if there is one, and drops the cookie. */
  @DeleteMapping
  ResponseEntity<Void> end(@CookieValue(name = SessaoCookie.NAME, required = false) String value) {
    if (!isBlank(value)) {
      sessaoService.end(new TokenSessao(value));
    }
    return ResponseEntity.noContent()
        .header(HttpHeaders.SET_COOKIE, cookie.clear().toString())
        .build();
  }

  @ExceptionHandler(InvalidSessionException.class)
  ResponseEntity<Object> refused(InvalidSessionException e) {
    LOG.info("Session not started: {}", e.getMessage());
    return problem(HttpStatus.UNAUTHORIZED, "Invalid authorization code");
  }

  @ExceptionHandler(IdentityProviderUnavailableException.class)
  ResponseEntity<Object> unavailable(IdentityProviderUnavailableException e) {
    LOG.warn("Identity provider unavailable", e);
    return problem(HttpStatus.SERVICE_UNAVAILABLE, "Identity provider unavailable");
  }

  /** Body of {@code POST /api/iam/sessao}: what the provider sent back to the SPA's callback. */
  record StartRequest(String code, String codeVerifier, String redirectUri) {}

  /** Body of a started or renewed session. The refresh token is never part of it. */
  record AccessTokenResponse(String accessToken, long expiresIn) {}

  private ResponseEntity<Object> withSession(SessaoTokens tokens) {
    return ResponseEntity.ok()
        .header(HttpHeaders.SET_COOKIE, cookie.create(tokens.token(), tokens.validade()).toString())
        .body(
            new AccessTokenResponse(
                tokens.accessToken(), tokens.accessTokenValidity().toSeconds()));
  }

  private ResponseEntity<Object> invalidSession(InvalidSessionException e) {
    LOG.info("Session not renewed: {}", e.getMessage());
    return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
        .header(HttpHeaders.SET_COOKIE, cookie.clear().toString())
        .body(ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Invalid session"));
  }

  private static ResponseEntity<Object> problem(HttpStatus status, String detail) {
    return ResponseEntity.status(status).body(ProblemDetail.forStatusAndDetail(status, detail));
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
