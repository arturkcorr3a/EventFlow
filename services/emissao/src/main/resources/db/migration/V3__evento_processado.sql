-- Messages already consumed (EVENTO_PROCESSADO in docs/modelo-dados-conceitual.md, section 9.2).
-- Written in the transaction that applies the effect: a repeated message is found here and skipped.
CREATE TABLE evento_processado (
    consumidor    text        NOT NULL,
    evento_id     text        NOT NULL,
    origem        text        NOT NULL,
    processado_em timestamptz NOT NULL,
    PRIMARY KEY (consumidor, evento_id)
);
