package br.pucrs.eventflow.simulador.api;

import java.math.BigDecimal;

/** Body of {@code POST /api/simulador-pagamento/cobrancas}. */
record CobrancaRequest(
    String referencia, BigDecimal valor, String numeroCartao, String urlRetorno) {}
