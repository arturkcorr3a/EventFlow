-- Ingestion tables for Telemetria (US-41, docs/modelo-dados-conceitual.md §8 and §9.2).

CREATE TABLE evento_ref (
  evento_id UUID PRIMARY KEY,
  organizador_usuario_id UUID NOT NULL,
  nome TEXT NOT NULL
);

CREATE INDEX evento_ref_organizador_idx ON evento_ref (organizador_usuario_id);

CREATE TABLE setor_ref (
  setor_id UUID PRIMARY KEY,
  evento_id UUID NOT NULL REFERENCES evento_ref (evento_id) ON DELETE CASCADE,
  nome TEXT NOT NULL,
  capacidade INTEGER NOT NULL CHECK (capacidade > 0)
);

CREATE INDEX setor_ref_evento_idx ON setor_ref (evento_id);

CREATE TABLE evento_navegacao (
  id UUID PRIMARY KEY,
  evento_id UUID NOT NULL,
  sessao_id TEXT NOT NULL,
  cliente_id UUID,
  tipo TEXT NOT NULL CHECK (tipo IN ('VISUALIZACAO_EVENTO', 'SELECAO_ASSENTO', 'INICIO_CHECKOUT')),
  setor_id UUID,
  ocorrido_em TIMESTAMPTZ NOT NULL
);

CREATE INDEX evento_navegacao_evento_ocorrido_idx ON evento_navegacao (evento_id, ocorrido_em);

CREATE TABLE evento_processado (
  consumidor TEXT NOT NULL,
  evento_id TEXT NOT NULL,
  origem TEXT NOT NULL,
  processado_em TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (consumidor, evento_id)
);
