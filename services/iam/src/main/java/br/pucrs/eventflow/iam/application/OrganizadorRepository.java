package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.Cnpj;
import br.pucrs.eventflow.iam.domain.EstadoOrganizador;
import br.pucrs.eventflow.iam.domain.Organizador;
import java.util.Optional;
import java.util.UUID;

/** Storage of the accreditation requests (outbound port). */
public interface OrganizadorRepository {

  /**
   * Stores a new request. Throws {@link CnpjDuplicadoException} when its CNPJ is taken and {@link
   * SolicitacaoExistenteException} when its person already has a request, also when two concurrent
   * requests collide.
   */
  void insert(Organizador organizador);

  /** Whether some request, in any state, has this CNPJ. */
  boolean existsByCnpj(Cnpj cnpj);

  /** The request with this id, with its person. */
  Optional<OrganizadorComResponsavel> findById(UUID id);

  /** The request of the person whose identity provider account has this id. */
  Optional<OrganizadorComResponsavel> findByKeycloakId(UUID keycloakId);

  /**
   * Stores the decision only if the request is still in {@code expected}. Returns whether it was
   * stored: false means another decision was stored first.
   */
  boolean updateDecision(Organizador decided, EstadoOrganizador expected);

  /** A page of requests, oldest first, optionally only those in {@code estado}. */
  Pagina<OrganizadorComResponsavel> list(EstadoOrganizador estado, int page, int size);
}
