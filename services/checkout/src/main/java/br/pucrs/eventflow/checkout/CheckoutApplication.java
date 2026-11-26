package br.pucrs.eventflow.checkout;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Entry point of the checkout service. */
@SpringBootApplication
public class CheckoutApplication {

  /**
   * Starts the service.
   *
   * @param args command-line arguments, passed on to Spring Boot
   */
  public static void main(String[] args) {
    SpringApplication.run(CheckoutApplication.class, args);
  }
}
