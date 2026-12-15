package br.pucrs.eventflow.simulador;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Entry point of the payment gateway simulator (US-29). */
@SpringBootApplication
public class SimuladorApplication {

  /**
   * Starts the service.
   *
   * @param args command-line arguments, passed on to Spring Boot
   */
  public static void main(String[] args) {
    SpringApplication.run(SimuladorApplication.class, args);
  }
}
