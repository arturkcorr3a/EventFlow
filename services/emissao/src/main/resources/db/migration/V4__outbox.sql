-- Transactional outbox (docs/modelo-dados-conceitual.md, section 9.1), as in the Inventário: the
-- ticket.issued of an order is written in the transaction that issues the tickets, and a worker
-- publishes the pending rows to Kafka.
CREATE TABLE outbox (
    id            uuid PRIMARY KEY,
    sequencia     bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    agregado_tipo text        NOT NULL,
    agregado_id   uuid        NOT NULL,
    tipo_evento   text        NOT NULL,
    payload       jsonb       NOT NULL,
    criado_em     timestamptz NOT NULL,
    publicado_em  timestamptz
);

CREATE INDEX outbox_pendente_idx ON outbox (sequencia) WHERE publicado_em IS NULL;
