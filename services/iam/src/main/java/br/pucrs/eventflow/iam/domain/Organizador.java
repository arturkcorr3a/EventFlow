package br.pucrs.eventflow.iam.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A producer's request to act as organizer, and the Admin's decision on it (ORGANIZADOR in
 * docs/modelo-dados-conceitual.md, section 4). {@code usuarioId} is the local profile of the person
 * who asked; {@code decididoEm} is the instant of the last decision, empty while pending.
 */
public record Organizador(
    UUID id,
    UUID usuarioId,
    String razaoSocial,
    Cnpj cnpj,
    String contato,
    EstadoOrganizador estado,
    Instant solicitadoEm,
    Instant decididoEm) {

  /** Longest company name or contact accepted. */
  public static final int MAX_TEXT_LENGTH = 200;

  /** Requires every field but {@code decididoEm}, which only a pending request may lack. */
  public Organizador {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(usuarioId, "usuarioId");
    Objects.requireNonNull(razaoSocial, "razaoSocial");
    Objects.requireNonNull(cnpj, "cnpj");
    Objects.requireNonNull(contato, "contato");
    Objects.requireNonNull(estado, "estado");
    Objects.requireNonNull(solicitadoEm, "solicitadoEm");
    if (decididoEm == null && estado != EstadoOrganizador.PENDENTE) {
      throw new IllegalArgumentException("a decided request needs decididoEm");
    }
  }

  /**
   * A new request, pending. Missing, blank or too long fields are reported together; a CNPJ that is
   * present but invalid throws {@link CnpjInvalidoException}.
   */
  public static Organizador solicitar(
      UUID usuarioId, String razaoSocial, String cnpj, String contato, Instant now) {
    List<String> invalid = new ArrayList<>();
    if (!isValidText(razaoSocial)) {
      invalid.add("razaoSocial");
    }
    if (cnpj == null || cnpj.isBlank()) {
      invalid.add("cnpj");
    }
    if (!isValidText(contato)) {
      invalid.add("contato");
    }
    if (!invalid.isEmpty()) {
      throw new SolicitacaoInvalidaException(invalid);
    }
    return new Organizador(
        UUID.randomUUID(),
        usuarioId,
        razaoSocial.strip(),
        Cnpj.parse(cnpj),
        contato.strip(),
        EstadoOrganizador.PENDENTE,
        now,
        null);
  }

  /** Approves a pending or suspended request; the person gets the ORGANIZADOR role. */
  public Organizador aprovar(Instant now) {
    if (estado == EstadoOrganizador.APROVADO) {
      throw new TransicaoInvalidaException("Request " + id + " is already approved");
    }
    return decide(EstadoOrganizador.APROVADO, now);
  }

  /** Suspends a pending or approved request; the person loses the ORGANIZADOR role. */
  public Organizador suspender(Instant now) {
    if (estado == EstadoOrganizador.SUSPENSO) {
      throw new TransicaoInvalidaException("Request " + id + " is already suspended");
    }
    return decide(EstadoOrganizador.SUSPENSO, now);
  }

  /** Whether the person must hold the ORGANIZADOR role in the identity provider. */
  public boolean temPapelOrganizador() {
    return estado == EstadoOrganizador.APROVADO;
  }

  private Organizador decide(EstadoOrganizador novo, Instant now) {
    Objects.requireNonNull(now, "now");
    return new Organizador(id, usuarioId, razaoSocial, cnpj, contato, novo, solicitadoEm, now);
  }

  private static boolean isValidText(String value) {
    return value != null && !value.isBlank() && value.strip().length() <= MAX_TEXT_LENGTH;
  }
}
