# Spec Delta

## MODIFIED Requirements

### Requirement: Estados finais da reserva
O Inventário DEVE (MUST) tratar `EXPIRADA` e `CANCELADA` como estados finais: nenhuma transição sai deles. Uma confirmação de pagamento só é aceita para uma reserva `ATIVA` cujo pagamento aconteceu antes de `expira_em`; um pagamento feito depois do prazo é recusado, mesmo que o worker ainda não tenha expirado a reserva, e um pagamento feito no prazo é aceito enquanto a reserva continuar `ATIVA`, mesmo que a confirmação chegue depois do prazo (US-30).

#### Scenario: Pagamento depois da expiração
- **QUANDO** a confirmação de pagamento chega para uma reserva `EXPIRADA`
- **ENTÃO** a confirmação é recusada e a reserva continua `EXPIRADA`

#### Scenario: Pagamento depois do prazo, antes do worker
- **QUANDO** a confirmação de um pagamento feito depois de `expira_em` chega para uma reserva ainda `ATIVA`
- **ENTÃO** a confirmação é recusada

#### Scenario: Pagamento no prazo confirmado depois do prazo, antes do worker
- **QUANDO** a confirmação de um pagamento feito antes de `expira_em` chega, depois de `expira_em`, para uma reserva ainda `ATIVA`
- **ENTÃO** a reserva passa a `CONFIRMADA`
