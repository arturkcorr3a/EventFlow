-- Temporary reservations (RESERVA and RESERVA_ITEM in docs/modelo-dados-conceitual.md, section 5).
-- Each item is one place: it points to the seat in a numbered sector and has no seat in a
-- standing sector.
CREATE TABLE reserva (
    id           uuid        PRIMARY KEY,
    evento_id    uuid        NOT NULL REFERENCES evento (id),
    cliente_id   uuid        NOT NULL,
    estado       text        NOT NULL
        CHECK (estado IN ('ATIVA', 'CONFIRMADA', 'EXPIRADA', 'CANCELADA')),
    criada_em    timestamptz NOT NULL,
    expira_em    timestamptz NOT NULL,
    encerrada_em timestamptz,
    CHECK (expira_em > criada_em)
);

CREATE INDEX reserva_cliente_id_idx ON reserva (cliente_id);

CREATE TABLE reserva_item (
    id             uuid           PRIMARY KEY,
    reserva_id     uuid           NOT NULL REFERENCES reserva (id),
    setor_id       uuid           NOT NULL REFERENCES setor (id),
    lote_id        uuid           NOT NULL REFERENCES lote (id),
    assento_id     uuid           REFERENCES assento (id),
    preco_unitario numeric(12, 2) NOT NULL CHECK (preco_unitario >= 0)
);

CREATE INDEX reserva_item_reserva_id_idx ON reserva_item (reserva_id);
CREATE INDEX reserva_item_assento_id_idx ON reserva_item (assento_id) WHERE assento_id IS NOT NULL;
