-- Credential audit trail (AUDITORIA_CREDENCIAL in docs/modelo-dados-conceitual.md, section 4, US-17).
-- Rows are imported from the events of Keycloak (design of US-17, D3 to D5).
--
-- Version 4 on purpose: V3 belongs to US-15 (ORGANIZADOR). With outOfOrder off, a new database
-- applies V1, V2, V3 and V4 in order; this branch alone applies V4 right after V2.
CREATE TABLE auditoria_credencial (
    id                 uuid        PRIMARY KEY,
    -- Local profile of the account, when it already existed at import time.
    usuario_id         uuid        REFERENCES usuario (id),
    -- Keycloak account the event refers to (sub of the JWT); null for a login with an unknown e-mail.
    keycloak_id        uuid,
    tipo               text        NOT NULL CHECK (tipo IN ('LOGIN', 'FALHA_LOGIN', 'LOGOUT',
                                                            'TROCA_SENHA', 'ALTERACAO_PAPEL',
                                                            'BLOQUEIO')),
    ip                 inet,
    detalhes           jsonb       NOT NULL DEFAULT '{}'::jsonb,
    ocorrido_em        timestamptz NOT NULL,
    -- Id of the Keycloak event: importing the same event twice keeps a single row.
    keycloak_evento_id text        NOT NULL UNIQUE,
    registrado_em      timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX auditoria_credencial_ocorrido_em_idx ON auditoria_credencial (ocorrido_em DESC);
CREATE INDEX auditoria_credencial_keycloak_id_idx ON auditoria_credencial (keycloak_id, ocorrido_em DESC);
CREATE INDEX auditoria_credencial_usuario_id_idx ON auditoria_credencial (usuario_id, ocorrido_em DESC);
CREATE INDEX auditoria_credencial_tipo_idx ON auditoria_credencial (tipo, ocorrido_em DESC);
CREATE INDEX auditoria_credencial_email_idx ON auditoria_credencial (lower(detalhes ->> 'email'));

-- The address Keycloak saw, or null when it is not a valid one, so a bad value never stops the
-- import. In PL/pgSQL because a CASE with a plain cast may be folded, and fail, while planning.
CREATE FUNCTION auditoria_credencial_ip(valor text) RETURNS inet
    LANGUAGE plpgsql IMMUTABLE AS
$$
BEGIN
    RETURN valor::inet;
EXCEPTION
    WHEN invalid_text_representation THEN
        RETURN NULL;
END;
$$;

-- Append only. The service and Flyway share the database user that owns the table, so revoking
-- UPDATE and DELETE would not hold (the owner can grant them back): triggers refuse them instead.
CREATE FUNCTION auditoria_credencial_somente_inclusao() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'auditoria_credencial is append-only: % is not allowed', TG_OP
        USING ERRCODE = 'insufficient_privilege';
END;
$$;

CREATE TRIGGER auditoria_credencial_sem_alteracao
    BEFORE UPDATE OR DELETE ON auditoria_credencial
    FOR EACH ROW EXECUTE FUNCTION auditoria_credencial_somente_inclusao();

CREATE TRIGGER auditoria_credencial_sem_truncate
    BEFORE TRUNCATE ON auditoria_credencial
    FOR EACH STATEMENT EXECUTE FUNCTION auditoria_credencial_somente_inclusao();

-- Read position in each feed of Keycloak events: the instant of the latest event imported.
CREATE TABLE auditoria_cursor (
    fonte            text        PRIMARY KEY CHECK (fonte IN ('USUARIO', 'ADMIN')),
    ultimo_evento_em timestamptz NOT NULL,
    atualizado_em    timestamptz NOT NULL
);
