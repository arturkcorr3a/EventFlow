# Spec Delta

## ADDED Requirements

### Requirement: Desistir da reserva
A SPA DEVE (MUST) oferecer na página `/reservas/:reservaId`, enquanto a reserva está `ATIVA` e no prazo, o botão "Desistir da reserva", que chama `POST /api/inventario/reservas/{id}/cancelamento` com o access token. Em sucesso, a página mostra "Reserva cancelada. Os lugares voltaram à venda." sem contagem nem botão; em falha, mostra "Não foi possível cancelar a reserva." e mantém a reserva na tela.

#### Scenario: Cliente desiste
- **QUANDO** o cliente clica em "Desistir da reserva" numa reserva `ATIVA`
- **ENTÃO** a SPA chama a rota de cancelamento com `Authorization: Bearer`
- **E** mostra "Reserva cancelada. Os lugares voltaram à venda."

#### Scenario: Falha no cancelamento
- **QUANDO** a rota de cancelamento responde com erro
- **ENTÃO** a SPA mostra "Não foi possível cancelar a reserva."

#### Scenario: Reserva encerrada não tem botão
- **QUANDO** a reserva está `EXPIRADA` ou `CANCELADA`, ou o prazo chegou a zero na tela
- **ENTÃO** a página não mostra o botão "Desistir da reserva"
