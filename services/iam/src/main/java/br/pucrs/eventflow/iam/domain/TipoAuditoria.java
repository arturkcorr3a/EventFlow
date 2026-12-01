package br.pucrs.eventflow.iam.domain;

/** Kinds of credential event kept in the audit trail ({@code AUDITORIA_CREDENCIAL.tipo}). */
public enum TipoAuditoria {
  LOGIN,
  FALHA_LOGIN,
  LOGOUT,
  TROCA_SENHA,
  ALTERACAO_PAPEL,
  BLOQUEIO
}
