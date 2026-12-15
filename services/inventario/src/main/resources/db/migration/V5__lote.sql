-- Lots of tickets of a sector (US-20): price, quantity and sale period. quantidade_disponivel is
-- decremented by the reservations (US-23). The lot on sale is computed, not stored.
CREATE TABLE lote (
    id                   uuid PRIMARY KEY,
    setor_id             uuid           NOT NULL REFERENCES setor (id) ON DELETE CASCADE,
    nome                 text           NOT NULL,
    ordem                int            NOT NULL DEFAULT 0,
    preco                numeric(10, 2) NOT NULL CHECK (preco >= 0),
    quantidade           int            NOT NULL CHECK (quantidade > 0),
    quantidade_disponivel int           NOT NULL,
    inicio_venda         timestamptz    NOT NULL,
    fim_venda            timestamptz    NOT NULL,
    CONSTRAINT lote_disponivel_valida CHECK (quantidade_disponivel BETWEEN 0 AND quantidade),
    CONSTRAINT lote_periodo_valido CHECK (inicio_venda < fim_venda)
);

CREATE INDEX lote_setor_idx ON lote (setor_id, inicio_venda);
