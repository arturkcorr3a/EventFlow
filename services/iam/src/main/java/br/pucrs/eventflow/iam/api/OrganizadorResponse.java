package br.pucrs.eventflow.iam.api;

import br.pucrs.eventflow.iam.application.OrganizadorComResponsavel;
import br.pucrs.eventflow.iam.domain.Organizador;
import java.time.Instant;
import java.util.UUID;

/** An accreditation request as the API returns it, to the person and to the Admin. */
record OrganizadorResponse(
    UUID id,
    String razaoSocial,
    String cnpj,
    String contato,
    String estado,
    Instant solicitadoEm,
    Instant decididoEm,
    ResponsavelResponse responsavel) {

  /** Name and e-mail of the person who asked. */
  record ResponsavelResponse(String nome, String email) {}

  static OrganizadorResponse de(OrganizadorComResponsavel item) {
    Organizador organizador = item.organizador();
    return new OrganizadorResponse(
        organizador.id(),
        organizador.razaoSocial(),
        organizador.cnpj().value(),
        organizador.contato(),
        organizador.estado().name(),
        organizador.solicitadoEm(),
        organizador.decididoEm(),
        new ResponsavelResponse(item.responsavel().nome(), item.responsavel().email()));
  }
}
