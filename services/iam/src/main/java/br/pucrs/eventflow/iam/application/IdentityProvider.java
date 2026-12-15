package br.pucrs.eventflow.iam.application;

/**
 * Token and logout endpoints of the identity provider (outbound port).
 *
 * <p>Every method throws {@link InvalidSessionException} when the provider refuses the grant (code
 * or refresh token invalid, expired or revoked) and {@link IdentityProviderUnavailableException}
 * when it cannot be reached or fails.
 */
public interface IdentityProvider {

  /** Redeems an authorization code of the PKCE login for the session's tokens. */
  ProviderTokens exchangeCode(String code, String codeVerifier, String redirectUri);

  /** Renews the session's tokens with its refresh token. */
  ProviderTokens refresh(String refreshToken);

  /** Ends the session in the provider, so that its refresh token stops working. */
  void logout(String refreshToken);
}
