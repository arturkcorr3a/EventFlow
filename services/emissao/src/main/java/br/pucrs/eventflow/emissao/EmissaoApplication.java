package br.pucrs.eventflow.emissao;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Entry point of the emissao service. */
@SpringBootApplication
public class EmissaoApplication {

  /**
   * Starts the service.
   *
   * @param args command-line arguments, passed on to Spring Boot
   */
  public static void main(String[] args) {
    SpringApplication.run(EmissaoApplication.class, args);
  }
}
