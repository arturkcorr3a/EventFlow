-- Receipt notifications (NOTIFICACAO in docs/modelo-dados-conceitual.md, section 7; US-36).
-- Registered when ticket.issued is consumed and sent by a worker, so that an e-mail server that is
-- down never holds the purchase: each attempt is counted, with the last error and the next try.
CREATE TABLE notificacao (
    id                   uuid        PRIMARY KEY,
    pedido_id            uuid        NOT NULL,
    canal                text        NOT NULL CHECK (canal IN ('EMAIL')),
    destinatario         text        NOT NULL,
    estado               text        NOT NULL CHECK (estado IN ('PENDENTE', 'ENVIADA', 'FALHA')),
    tentativas           integer     NOT NULL DEFAULT 0 CHECK (tentativas >= 0),
    ultimo_erro          text,
    criada_em            timestamptz NOT NULL,
    -- When the next attempt is due; not in the data model, needed for the growing wait (D3).
    proxima_tentativa_em timestamptz NOT NULL,
    enviada_em           timestamptz,
    -- One e-mail per order (US-36.4).
    CONSTRAINT notificacao_pedido_canal_uk UNIQUE (pedido_id, canal)
);

CREATE INDEX notificacao_pendente_idx ON notificacao (proxima_tentativa_em)
    WHERE estado = 'PENDENTE';
