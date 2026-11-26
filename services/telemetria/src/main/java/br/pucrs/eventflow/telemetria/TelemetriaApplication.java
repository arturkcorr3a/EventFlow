package br.pucrs.eventflow.telemetria;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Entry point of the telemetria service. */
@SpringBootApplication
public class TelemetriaApplication {

  /**
   * Starts the service.
   *
   * @param args command-line arguments, passed on to Spring Boot
   */
  public static void main(String[] args) {
    SpringApplication.run(TelemetriaApplication.class, args);
  }
}
