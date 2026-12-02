-- The expiration worker (US-24, design D1) looks for active reservations past their deadline.
-- The partial index keeps that scan cheap as closed reservations pile up.
CREATE INDEX reserva_ativa_expira_em_idx ON reserva (expira_em) WHERE estado = 'ATIVA';
