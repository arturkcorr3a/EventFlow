-- Idempotency-Key of the purchase routes (CHAVE_IDEMPOTENCIA in docs/modelo-dados-conceitual.md,
-- section 9.3; US-28). A key belongs to one customer and one operation. The row is committed as
-- EM_PROCESSAMENTO before the request runs, so that a concurrent request sees it, and is completed
-- with the response in the same transaction as the order (or, in US-30, the payment).
CREATE TABLE chave_idempotencia (
    cliente_id     uuid        NOT NULL,
    operacao       text        NOT NULL CHECK (operacao IN ('CRIAR_PEDIDO', 'PAGAR_PEDIDO')),
    chave          text        NOT NULL CHECK (char_length(chave) BETWEEN 1 AND 255),
    -- SHA-256 of the canonical request (body and path parameters).
    hash_corpo     text        NOT NULL,
    estado         text        NOT NULL CHECK (estado IN ('EM_PROCESSAMENTO', 'CONCLUIDA')),
    -- Both filled only when CONCLUIDA; only successful responses are stored.
    status_http    integer,
    corpo_resposta jsonb,
    -- Also the mark of the claim: completion and release match on it (design D5).
    criada_em      timestamptz NOT NULL,
    expira_em      timestamptz NOT NULL,
    PRIMARY KEY (cliente_id, operacao, chave),
    CHECK (estado = 'EM_PROCESSAMENTO' OR (status_http IS NOT NULL AND corpo_resposta IS NOT NULL))
);

-- Cleanup of the expired keys.
CREATE INDEX chave_idempotencia_expira_em_idx ON chave_idempotencia (expira_em);
