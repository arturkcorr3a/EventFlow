-- Payment attempts of an order (PAGAMENTO in docs/modelo-dados-conceitual.md, section 6; US-30).
-- An order has one row per attempt: a refused or failed attempt lets the customer try again. The id
-- is also the Idempotency-Key and the referencia of the charge in the payment gateway.
CREATE TABLE pagamento (
    id                   uuid           PRIMARY KEY,
    pedido_id            uuid           NOT NULL REFERENCES pedido (id),
    estado               text           NOT NULL
        CHECK (estado IN ('PENDENTE', 'APROVADO', 'RECUSADO', 'FALHA', 'ESTORNO_PENDENTE',
                          'ESTORNADO')),
    valor                numeric(12, 2) NOT NULL CHECK (valor >= 0),
    -- Empty until the gateway answers the charge or its webhook arrives.
    gateway_transacao_id text           UNIQUE,
    motivo_recusa        text,
    iniciado_em          timestamptz    NOT NULL,
    concluido_em         timestamptz,
    estornado_em         timestamptz,
    -- A refund always refers to a charge.
    CHECK (estado NOT IN ('ESTORNO_PENDENTE', 'ESTORNADO') OR gateway_transacao_id IS NOT NULL)
);

CREATE INDEX pagamento_pedido_id_idx ON pagamento (pedido_id, iniciado_em);

-- No double charge (section 6): at most one attempt waiting for the gateway and at most one
-- approved attempt per order.
CREATE UNIQUE INDEX pagamento_um_pendente_idx ON pagamento (pedido_id) WHERE estado = 'PENDENTE';
CREATE UNIQUE INDEX pagamento_um_aprovado_idx ON pagamento (pedido_id) WHERE estado = 'APROVADO';

-- Scanned by the refund worker (design D3).
CREATE INDEX pagamento_estorno_pendente_idx ON pagamento (concluido_em)
    WHERE estado = 'ESTORNO_PENDENTE';
