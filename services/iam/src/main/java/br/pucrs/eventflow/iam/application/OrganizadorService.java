package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.EstadoOrganizador;
import br.pucrs.eventflow.iam.domain.Organizador;
import br.pucrs.eventflow.iam.domain.Papel;
import br.pucrs.eventflow.iam.domain.TransicaoInvalidaException;
import br.pucrs.eventflow.iam.domain.Usuario;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Accreditation of producers as organizers: the request made by the person, and the Admin's
 * decisions, which change the state of the request together with the ORGANIZADOR role in the
 * identity provider (US-15).
 *
 * <p>A decision changes the role first and stores the state after, only if no other decision was
 * stored in between. When storing fails, the role is reconciled with the state that is stored
 * (design D4 of US-15).
 */
@Service
public class OrganizadorService {

  private static final Logger LOG = LoggerFactory.getLogger(OrganizadorService.class);

  private final OrganizadorRepository repository;
  private final UsuarioService usuarioService;
  private final RoleAdmin roleAdmin;
  private final Clock clock;

  /** Creates the use case over the request storage, the profiles and the identity provider. */
  public OrganizadorService(
      OrganizadorRepository repository,
      UsuarioService usuarioService,
      RoleAdmin roleAdmin,
      Clock clock) {
    this.repository = repository;
    this.usuarioService = usuarioService;
    this.roleAdmin = roleAdmin;
    this.clock = clock;
  }

  /**
   * Stores a pending request of the person identified by the token, whose profile is synchronized
   * first, as in {@code GET /api/iam/me}. No role changes.
   */
  public OrganizadorComResponsavel solicitar(
      UUID keycloakId, String nome, String email, String razaoSocial, String cnpj, String contato) {
    Usuario usuario = usuarioService.syncProfile(keycloakId, nome, email);
    Organizador organizador =
        Organizador.solicitar(usuario.id(), razaoSocial, cnpj, contato, now());
    if (repository.findByKeycloakId(keycloakId).isPresent()) {
      throw new SolicitacaoExistenteException("User " + usuario.id() + " already has a request");
    }
    if (repository.existsByCnpj(organizador.cnpj())) {
      throw new CnpjDuplicadoException("CNPJ already requested: " + organizador.cnpj().value());
    }
    // A concurrent request with the same person or CNPJ is still refused by the unique constraints.
    repository.insert(organizador);
    return new OrganizadorComResponsavel(
        organizador, new Responsavel(keycloakId, usuario.nome(), usuario.email()));
  }

  /** The request of the person identified by the token. */
  public OrganizadorComResponsavel minhaSolicitacao(UUID keycloakId) {
    return repository
        .findByKeycloakId(keycloakId)
        .orElseThrow(
            () -> new SolicitacaoNaoEncontradaException("User " + keycloakId + " has no request"));
  }

  /** A page of requests for the Admin, oldest first; {@code estado} null lists every state. */
  public Pagina<OrganizadorComResponsavel> listar(EstadoOrganizador estado, int page, int size) {
    return repository.list(estado, page, size);
  }

  /** Approves the request and gives its person the ORGANIZADOR role. */
  public OrganizadorComResponsavel aprovar(UUID id) {
    return decide(id, Organizador::aprovar);
  }

  /** Suspends the request and takes the ORGANIZADOR role from its person. */
  public OrganizadorComResponsavel suspender(UUID id) {
    return decide(id, Organizador::suspender);
  }

  private OrganizadorComResponsavel decide(
      UUID id, BiFunction<Organizador, Instant, Organizador> decision) {
    OrganizadorComResponsavel current =
        repository
            .findById(id)
            .orElseThrow(() -> new SolicitacaoNaoEncontradaException("No request " + id));
    Organizador before = current.organizador();
    Organizador decided = decision.apply(before, now());
    UUID account = current.responsavel().keycloakId();

    // The identity provider first: if it fails, nothing was stored and the Admin can retry.
    applyRole(account, decided.temPapelOrganizador());
    boolean stored;
    try {
      stored = repository.updateDecision(decided, before.estado());
    } catch (RuntimeException e) {
      reconcile(id, account, before.temPapelOrganizador());
      throw e;
    }
    if (!stored) {
      reconcile(id, account, before.temPapelOrganizador());
      throw new TransicaoInvalidaException("Request " + id + " was decided concurrently");
    }
    LOG.info("Request {} is now {}", id, decided.estado());
    return new OrganizadorComResponsavel(decided, current.responsavel());
  }

  /**
   * Makes the role match the state that is stored, which another decision may have changed. If the
   * state cannot be read, the role goes back to what it was before this decision.
   */
  private void reconcile(UUID id, UUID account, boolean roleBefore) {
    boolean expected;
    try {
      expected =
          repository
              .findById(id)
              .map(stored -> stored.organizador().temPapelOrganizador())
              .orElse(roleBefore);
    } catch (RuntimeException e) {
      expected = roleBefore;
    }
    try {
      applyRole(account, expected);
    } catch (RuntimeException e) {
      LOG.error(
          "Role ORGANIZADOR of account {} may not match request {}: it should be {}; repeat the"
              + " decision that matches the stored state",
          account,
          id,
          expected ? "granted" : "revoked",
          e);
    }
  }

  private void applyRole(UUID account, boolean organizador) {
    if (organizador) {
      roleAdmin.grant(account, Papel.ORGANIZADOR);
    } else {
      roleAdmin.revoke(account, Papel.ORGANIZADOR);
    }
  }

  /** Truncated to the precision of PostgreSQL timestamps, so that stored values compare equal. */
  private Instant now() {
    return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
  }
}
