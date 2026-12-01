/**
 * Outbound adapter for the HTTP endpoints of Keycloak: token and logout of the OIDC API, and the
 * events of the realm read through the Admin API.
 *
 * <p>Implements the ports declared in {@code application}. Depends only on {@code application} and
 * {@code domain}.
 */
package br.pucrs.eventflow.iam.keycloak;
