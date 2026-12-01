-- Events sold on the platform (US-18). Sectors, lots and seats reference it from US-19 on.
CREATE TABLE evento (
    id                     uuid PRIMARY KEY,
    organizador_usuario_id uuid        NOT NULL,
    nome                   text        NOT NULL,
    descricao              text        NOT NULL,
    categoria              text        NOT NULL,
    data_hora              timestamptz NOT NULL,
    local                  text        NOT NULL,
    cidade                 text        NOT NULL,
    imagem_url             text,
    abertura_vendas_em     timestamptz NOT NULL,
    estado                 text        NOT NULL
        CONSTRAINT evento_estado_valido CHECK (estado IN ('RASCUNHO', 'PUBLICADO', 'ENCERRADO', 'CANCELADO')),
    criado_em              timestamptz NOT NULL
);

CREATE INDEX evento_organizador_idx ON evento (organizador_usuario_id, criado_em DESC);
CREATE INDEX evento_publicado_idx ON evento (data_hora) WHERE estado = 'PUBLICADO';
