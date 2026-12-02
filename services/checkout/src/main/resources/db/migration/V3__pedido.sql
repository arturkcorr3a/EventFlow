-- Orders and their state machine (PEDIDO, ITEM_PEDIDO and HISTORICO_PEDIDO in
-- docs/modelo-dados-conceitual.md, section 6; US-27). The customer, event, sector and seat data are
-- copies: the Emissão never reads other databases, so order.paid carries them.
CREATE TABLE pedido (
    id               uuid           PRIMARY KEY,
    cliente_id       uuid           NOT NULL,
    cliente_nome     text           NOT NULL,
    cliente_email    text           NOT NULL,
    -- One reservation, one order (US-28 relies on it).
    reserva_id       uuid           NOT NULL UNIQUE,
    evento_id        uuid           NOT NULL,
    evento_nome      text           NOT NULL,
    evento_data_hora timestamptz    NOT NULL,
    evento_local     text           NOT NULL,
    estado           text           NOT NULL
        CHECK (estado IN ('CRIADO', 'RESERVADO', 'AGUARDANDO', 'PAGO', 'EXPIRADO')),
    valor_total      numeric(12, 2) NOT NULL CHECK (valor_total >= 0),
    expira_em        timestamptz    NOT NULL,
    versao           integer        NOT NULL DEFAULT 0,
    criado_em        timestamptz    NOT NULL
);

CREATE INDEX pedido_cliente_id_idx ON pedido (cliente_id);

CREATE TABLE item_pedido (
    id             uuid           PRIMARY KEY,
    pedido_id      uuid           NOT NULL REFERENCES pedido (id),
    setor_id       uuid           NOT NULL,
    setor_nome     text           NOT NULL,
    -- Both empty in a standing sector.
    assento_id     uuid,
    assento_rotulo text,
    preco_unitario numeric(12, 2) NOT NULL CHECK (preco_unitario >= 0)
);

CREATE INDEX item_pedido_pedido_id_idx ON item_pedido (pedido_id);

-- Accepted and rejected transitions (aceita = false), written in the transaction of the attempt.
CREATE TABLE historico_pedido (
    id             uuid        PRIMARY KEY,
    pedido_id      uuid        NOT NULL REFERENCES pedido (id),
    estado_origem  text        NOT NULL
        CHECK (estado_origem IN ('CRIADO', 'RESERVADO', 'AGUARDANDO', 'PAGO', 'EXPIRADO')),
    estado_destino text        NOT NULL
        CHECK (estado_destino IN ('CRIADO', 'RESERVADO', 'AGUARDANDO', 'PAGO', 'EXPIRADO')),
    aceita         boolean     NOT NULL,
    motivo         text,
    ocorrido_em    timestamptz NOT NULL
);

CREATE INDEX historico_pedido_pedido_id_idx ON historico_pedido (pedido_id, ocorrido_em);
