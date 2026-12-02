package br.pucrs.eventflow.checkout.api;

/** Error body: a stable {@code codigo} for the SPA and a message for the user. */
record ErroResponse(String codigo, String mensagem) {}
