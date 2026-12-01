package br.pucrs.eventflow.iam.api;

/** A query parameter of an organizer route is out of range; answered with 400. */
class BadRequestException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  BadRequestException(String message) {
    super(message);
  }
}
