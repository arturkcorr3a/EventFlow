package br.pucrs.eventflow.inventario;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Entry point of the inventario service. */
@SpringBootApplication
public class InventarioApplication {

  /**
   * Starts the service.
   *
   * @param args command-line arguments, passed on to Spring Boot
   */
  public static void main(String[] args) {
    SpringApplication.run(InventarioApplication.class, args);
  }
}
