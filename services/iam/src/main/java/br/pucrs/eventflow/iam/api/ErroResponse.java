package br.pucrs.eventflow.iam.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Error body of the organizer and user management routes: a stable {@code codigo} for the SPA, a
 * message for the user and, for invalid requests, the names of the invalid fields (same shape as in
 * the Inventário).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record ErroResponse(String codigo, String mensagem, List<String> campos) {

  static ErroResponse simples(String codigo, String mensagem) {
    return new ErroResponse(codigo, mensagem, null);
  }
}
