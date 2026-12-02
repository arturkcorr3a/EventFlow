package br.pucrs.eventflow.simulador.application;

/** Failure answered on purpose by the error scenario: no charge is created. */
public class SimulatedFailureException extends RuntimeException {

  /** Creates the exception. */
  public SimulatedFailureException() {
    super("Simulated payment gateway failure");
  }
}
