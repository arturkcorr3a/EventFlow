package br.pucrs.eventflow.emissao.application;

import br.pucrs.eventflow.emissao.domain.ClaimsIngresso;
import java.util.Optional;

/**
 * Signs and verifies the token of a ticket's QR Code (US-35, design D2). The same claims always
 * give the same token.
 */
public interface TicketTokenSigner {

  /** The signed token carrying {@code claims}. */
  String sign(ClaimsIngresso claims);

  /**
   * The claims of a token signed by this service, or empty when the token was changed, signed with
   * another key or algorithm, or is not a token at all.
   */
  Optional<ClaimsIngresso> verify(String token);
}
