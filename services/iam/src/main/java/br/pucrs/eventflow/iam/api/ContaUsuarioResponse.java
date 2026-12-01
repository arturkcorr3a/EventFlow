package br.pucrs.eventflow.iam.api;

import br.pucrs.eventflow.iam.domain.ContaUsuario;
import br.pucrs.eventflow.iam.domain.EstadoUsuario;
import br.pucrs.eventflow.iam.domain.Papel;
import java.util.List;
import java.util.UUID;

/** An account in the Admin's search (US-16); {@code id} is the account id in Keycloak. */
record ContaUsuarioResponse(
    UUID id, String nome, String email, EstadoUsuario estado, List<Papel> papeis) {

  static ContaUsuarioResponse de(ContaUsuario conta) {
    return new ContaUsuarioResponse(
        conta.id(), conta.nome(), conta.email(), conta.estado(), conta.papeis());
  }
}
