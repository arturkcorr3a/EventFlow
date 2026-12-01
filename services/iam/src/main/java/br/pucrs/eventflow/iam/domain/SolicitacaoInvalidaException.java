package br.pucrs.eventflow.iam.domain;

import java.util.List;

/** Required fields of an accreditation request are missing, blank or too long. */
public class SolicitacaoInvalidaException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Names of the invalid fields, as the API calls them. */
  private final List<String> campos;

  /** Creates the exception with the names of the invalid fields. */
  public SolicitacaoInvalidaException(List<String> campos) {
    super("Invalid fields: " + String.join(", ", campos));
    this.campos = List.copyOf(campos);
  }

  /** Names of the invalid fields, as the API calls them. */
  public List<String> campos() {
    return campos;
  }
}
