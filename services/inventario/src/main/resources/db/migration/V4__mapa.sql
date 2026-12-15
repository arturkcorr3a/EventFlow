-- Seat map of an event (US-19): sectors, rows and seats. State and version of the seats are used
-- by the reservations (US-23 to US-25).
CREATE TABLE setor (
    id         uuid PRIMARY KEY,
    evento_id  uuid NOT NULL REFERENCES evento (id) ON DELETE CASCADE,
    nome       text NOT NULL,
    tipo       text NOT NULL CONSTRAINT setor_tipo_valido CHECK (tipo IN ('NUMERADO', 'PISTA')),
    capacidade int  NOT NULL CHECK (capacidade > 0),
    ordem      int  NOT NULL,
    CONSTRAINT setor_nome_unico UNIQUE (evento_id, nome)
);

CREATE TABLE fila (
    id       uuid PRIMARY KEY,
    setor_id uuid NOT NULL REFERENCES setor (id) ON DELETE CASCADE,
    rotulo   text NOT NULL,
    ordem    int  NOT NULL,
    CONSTRAINT fila_rotulo_unico UNIQUE (setor_id, rotulo)
);

CREATE TABLE assento (
    id      uuid PRIMARY KEY,
    fila_id uuid   NOT NULL REFERENCES fila (id) ON DELETE CASCADE,
    numero  text   NOT NULL,
    estado  text   NOT NULL DEFAULT 'LIVRE'
        CONSTRAINT assento_estado_valido CHECK (estado IN ('LIVRE', 'RESERVADO', 'VENDIDO')),
    versao  bigint NOT NULL DEFAULT 0,
    CONSTRAINT assento_numero_unico UNIQUE (fila_id, numero)
);

CREATE INDEX setor_evento_idx ON setor (evento_id, ordem);
