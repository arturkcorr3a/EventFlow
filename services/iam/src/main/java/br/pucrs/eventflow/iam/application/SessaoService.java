package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.Sessao;
import br.pucrs.eventflow.iam.domain.TokenSessao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Sessions of the SPA: the IAM keeps the identity provider's refresh token and hands the SPA an
 * opaque token instead, replaced on every renewal (design D1 and D3 of US-13).
 */
@Service
public class SessaoService {

  private static final Logger LOG = LoggerFactory.getLogger(SessaoService.class);

  private final SessaoRepository repository;
  private final IdentityProvider provider;

  /** Creates the use case over the session storage and the identity provider. */
  public SessaoService(SessaoRepository repository, IdentityProvider provider) {
    this.repository = repository;
    this.provider = provider;
  }

  /** Starts a session from the authorization code of a PKCE login. */
  public SessaoTokens start(String code, String codeVerifier, String redirectUri) {
    return store(provider.exchangeCode(code, codeVerifier, redirectUri));
  }

  /**
   * Renews the session of the token, which stops being valid: the result carries the token that
   * replaces it.
   *
   * <p>The session is taken out of storage before the provider is called, so a token is never
   * renewed twice. If the provider is unavailable, the session is put back, with the validity it
   * had, and the same token can be renewed later.
   */
  public SessaoTokens renew(TokenSessao token) {
    Sessao sessao =
        repository
            .take(token)
            .orElseThrow(() -> new InvalidSessionException("Unknown or expired session"));
    ProviderTokens tokens;
    try {
      tokens = provider.refresh(sessao.refreshToken());
    } catch (IdentityProviderUnavailableException e) {
      repository.saveIfAbsent(token, sessao);
      throw e;
    }
    return store(tokens);
  }

  /**
   * Ends the session of the token, if there is one, in storage and in the identity provider.
   *
   * <p>A failure of the provider is only logged: with the session out of storage, the token can no
   * longer be renewed.
   */
  public void end(TokenSessao token) {
    repository
        .take(token)
        .ifPresent(
            sessao -> {
              try {
                provider.logout(sessao.refreshToken());
              } catch (RuntimeException e) {
                LOG.warn("Could not end the session of {} in the identity provider", sessao, e);
              }
            });
  }

  private SessaoTokens store(ProviderTokens tokens) {
    TokenSessao token = TokenSessao.generate();
    Sessao sessao = new Sessao(tokens.refreshToken(), tokens.sub(), tokens.sessionValidity());
    repository.save(token, sessao);
    return new SessaoTokens(
        token, tokens.accessToken(), tokens.accessTokenValidity(), sessao.validade());
  }
}
