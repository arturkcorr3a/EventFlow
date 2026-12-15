package br.pucrs.eventflow.simulador.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Error body: a stable {@code codigo} for the caller and a message in Portuguese. */
@JsonInclude(JsonInclude.Include.NON_NULL)
record ErroResponse(String codigo, String mensagem, List<String> campos) {

  static ErroResponse simples(String codigo, String mensagem) {
    return new ErroResponse(codigo, mensagem, null);
  }
}
