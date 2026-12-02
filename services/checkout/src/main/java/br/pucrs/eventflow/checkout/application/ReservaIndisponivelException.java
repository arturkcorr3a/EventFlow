package br.pucrs.eventflow.checkout.application;

/**
 * The reservation can no longer be bought: it is not active, it is past its deadline or its event
 * left the catalog.
 */
public class ReservaIndisponivelException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a description for the logs. */
  public ReservaIndisponivelException(String detail) {
    super("reservation cannot be bought: " + detail);
  }
}
