package br.pucrs.eventflow.iam;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Entry point of the iam service. */
@SpringBootApplication
public class IamApplication {

  /**
   * Starts the service.
   *
   * @param args command-line arguments, passed on to Spring Boot
   */
  public static void main(String[] args) {
    SpringApplication.run(IamApplication.class, args);
  }
}
