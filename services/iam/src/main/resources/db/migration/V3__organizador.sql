-- Producer's accreditation request (ORGANIZADOR in docs/modelo-dados-conceitual.md, section 4).
-- The ORGANIZADOR role itself lives in Keycloak; estado changes together with it (US-15).
-- The CNPJ is kept without mask, in upper case (numeric or alphanumeric).
CREATE TABLE organizador (
    id            uuid        PRIMARY KEY,
    usuario_id    uuid        NOT NULL UNIQUE REFERENCES usuario (id),
    razao_social  text        NOT NULL,
    cnpj          text        NOT NULL UNIQUE,
    contato       text        NOT NULL,
    estado        text        NOT NULL CHECK (estado IN ('PENDENTE', 'APROVADO', 'SUSPENSO')),
    solicitado_em timestamptz NOT NULL,
    decidido_em   timestamptz,
    CHECK (estado = 'PENDENTE' OR decidido_em IS NOT NULL)
);

-- Admin listing: filtered by estado, oldest request first.
CREATE INDEX organizador_estado_solicitado_em ON organizador (estado, solicitado_em);
