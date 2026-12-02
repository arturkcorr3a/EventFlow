-- Continuous 1-minute metric window tables (US-42, docs/modelo-dados-conceitual.md §8).

CREATE TABLE metrica_janela (
  evento_id UUID NOT NULL,
  janela_inicio TIMESTAMPTZ NOT NULL,
  visitas INTEGER NOT NULL DEFAULT 0,
  ingressos_vendidos INTEGER NOT NULL DEFAULT 0,
  receita NUMERIC(14, 2) NOT NULL DEFAULT 0,
  reservas_criadas INTEGER NOT NULL DEFAULT 0,
  reservas_expiradas INTEGER NOT NULL DEFAULT 0,
  reservas_canceladas INTEGER NOT NULL DEFAULT 0,
  pedidos_pagos INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (evento_id, janela_inicio)
);

CREATE TABLE metrica_setor_janela (
  setor_id UUID NOT NULL,
  janela_inicio TIMESTAMPTZ NOT NULL,
  evento_id UUID NOT NULL,
  lugares_vendidos INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (setor_id, janela_inicio)
);

CREATE INDEX metrica_setor_janela_evento_idx
  ON metrica_setor_janela (evento_id, janela_inicio);
