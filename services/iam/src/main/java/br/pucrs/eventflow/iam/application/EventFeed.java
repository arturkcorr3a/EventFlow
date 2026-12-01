package br.pucrs.eventflow.iam.application;

/** The two feeds of events of the identity provider, each with its own read position. */
public enum EventFeed {
  /** Events of the users' own actions: login, logout, credential update, lockout. */
  USUARIO,
  /** Changes made through the administration API or console: roles, disabling, password reset. */
  ADMIN
}
