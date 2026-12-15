-- User profile (USUARIO in docs/modelo-dados-conceitual.md, section 4), linked to the Keycloak
-- account by the sub of the JWT. Keycloak owns the password and the roles, so neither is here.
CREATE TABLE usuario (
    id          uuid        PRIMARY KEY,
    keycloak_id uuid        NOT NULL UNIQUE,
    nome        text        NOT NULL,
    email       text        NOT NULL UNIQUE,
    estado      text        NOT NULL CHECK (estado IN ('ATIVO', 'BLOQUEADO')),
    criado_em   timestamptz NOT NULL
);
