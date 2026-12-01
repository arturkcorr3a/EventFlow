package br.pucrs.eventflow.inventario.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Error body: a stable {@code codigo} for the SPA and a message for the user. */
@JsonInclude(JsonInclude.Include.NON_NULL)
record ErroResponse(
    String codigo,
    String mensagem,
    List<String> campos,
    List<String> pendencias,
    List<String> problemas,
    List<String> assentos) {

  static ErroResponse simples(String codigo, String mensagem) {
    return new ErroResponse(codigo, mensagem, null, null, null, null);
  }
}
