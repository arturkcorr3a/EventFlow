-- Tickets issued from order.paid (INGRESSO in docs/modelo-dados-conceitual.md, section 7; US-34).
-- One row per item of the order, which is one place, so standing places also get one ticket each.
-- Event, place and holder are copies by value: the issued document never changes with the source.
CREATE TABLE ingresso (
    id               uuid        PRIMARY KEY,
    pedido_id        uuid        NOT NULL,
    item_pedido_id   uuid        NOT NULL,
    evento_id        uuid        NOT NULL,
    setor_id         uuid        NOT NULL,
    assento_id       uuid,
    cliente_id       uuid        NOT NULL,
    codigo           text        NOT NULL UNIQUE,
    evento_nome      text        NOT NULL,
    evento_data_hora timestamptz NOT NULL,
    evento_local     text        NOT NULL,
    setor_nome       text        NOT NULL,
    assento_rotulo   text,
    titular_nome     text        NOT NULL,
    -- Unit price paid for the place, a copy from order.paid shown on the receipt (US-36).
    preco_unitario   numeric(12, 2) NOT NULL CHECK (preco_unitario >= 0),
    qr_token         text        NOT NULL,
    pdf_ref          text        NOT NULL,
    estado           text        NOT NULL CHECK (estado IN ('EMITIDO', 'UTILIZADO')),
    emitido_em       timestamptz NOT NULL,
    -- A message republished with another eventId never issues a second ticket for an item.
    CONSTRAINT ingresso_pedido_item_uk UNIQUE (pedido_id, item_pedido_id)
);

-- A seat never has two tickets: the last barrier against overselling (US-34, design D4).
CREATE UNIQUE INDEX ingresso_evento_assento_uk ON ingresso (evento_id, assento_id)
    WHERE assento_id IS NOT NULL;

CREATE INDEX ingresso_pedido_id_idx ON ingresso (pedido_id);
