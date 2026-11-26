package br.pucrs.eventflow.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Entry point of the EventFlow API Gateway. */
@SpringBootApplication
public class GatewayApplication {

  /**
   * Starts the gateway.
   *
   * @param args command-line arguments, passed on to Spring Boot
   */
  public static void main(String[] args) {
    SpringApplication.run(GatewayApplication.class, args);
  }
}
