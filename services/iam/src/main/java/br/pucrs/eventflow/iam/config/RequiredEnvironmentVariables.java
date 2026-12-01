package br.pucrs.eventflow.iam.config;

import java.util.List;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

/**
 * Refuses to start the service when a required environment variable is missing.
 *
 * <p>Spring Boot keeps unresolved placeholders as literal text ({@code ${DB_URL}}), and the
 * resulting error does not name the variable. This check runs before any bean is created and fails
 * with the names of the missing variables.
 */
public final class RequiredEnvironmentVariables
    implements BeanFactoryPostProcessor, EnvironmentAware {

  static final List<String> NAMES =
      List.of(
          "DB_URL",
          "DB_USER",
          "DB_PASSWORD",
          "KEYCLOAK_ISSUER_URI",
          "KEYCLOAK_JWK_SET_URI",
          "KEYCLOAK_URL",
          "KEYCLOAK_SPA_CLIENT_ID",
          "KEYCLOAK_CLIENT_ID",
          "KEYCLOAK_CLIENT_SECRET",
          "REDIS_HOST",
          "REDIS_PORT",
          "REDIS_PASSWORD");

  private Environment environment;

  @Override
  public void setEnvironment(Environment environment) {
    this.environment = environment;
  }

  @Override
  public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
    List<String> missing =
        NAMES.stream().filter(name -> !environment.containsProperty(name)).toList();
    if (!missing.isEmpty()) {
      throw new IllegalStateException(
          "Missing required environment variables: " + String.join(", ", missing));
    }
  }
}
