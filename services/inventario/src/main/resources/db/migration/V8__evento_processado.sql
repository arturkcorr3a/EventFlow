-- Idempotent consumption (EVENTO_PROCESSADO in docs/modelo-dados-conceitual.md, section 9.2; US-32).
-- The consumer inserts the eventId of the message in the transaction that applies its effect; a key
-- that already exists means the message was handled before and is discarded.
CREATE TABLE evento_processado (
    consumidor    text        NOT NULL,
    evento_id     text        NOT NULL,
    -- Topic the message came from.
    origem        text        NOT NULL,
    processado_em timestamptz NOT NULL,
    PRIMARY KEY (consumidor, evento_id)
);
