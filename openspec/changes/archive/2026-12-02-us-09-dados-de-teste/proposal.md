# Proposal

## Why

O ambiente do Docker Compose (US-09) sobe vazio: o realm `eventflow` não tem usuários, o Inventário não tem eventos e a SPA ainda não tem as telas de reserva e de checkout. Para testar a plataforma de ponta a ponta, hoje é preciso criar contas pela SPA, dar papéis no console do Keycloak, cadastrar evento, mapa e lotes, publicar e então reservar, criar o pedido e pagar com `curl`, pedindo tokens à mão. São mais de vinte passos antes do primeiro pagamento, repetidos a cada `docker compose down -v`.

A US-09 diz que o ambiente evolui até a R2 e serve para desenvolver e demonstrar o sistema em qualquer máquina. Faltam os dados de teste.

## What Changes

- **`scripts/seed.sh`:** popula o ambiente que está de pé, só pelas APIs públicas (Admin API do Keycloak, IAM e Inventário pelo API Gateway). Cria:
  - **Usuários de todos os papéis**, com a mesma senha (`Eventflow@2026`, configurável): Admin, Operador, Organizador aprovado, Organizador com credenciamento pendente e dois Clientes.
  - **Seis eventos**, descritos em `scripts/seed/eventos.json` e com capas em `scripts/seed/*.jpg`: pista e setores numerados, virada de lote, um evento que esgota rápido, um com a venda ainda fechada e um rascunho com pendências.
  - Pode rodar de novo: mantém o que já existe e redefine as senhas.
- **`scripts/compra-teste.sh`:** faz uma compra de ponta a ponta pelas APIs, de um setor de pista: reserva, pedido com `Idempotency-Key` e pagamento no simulador. Espera o webhook e a confirmação no Inventário e imprime os ids e os links (SPA, Kafka UI, Grafana). Dá para parar na reserva ou no pedido e escolher evento, setor, quantidade, cartão de teste e comprador.
- **CI:** o smoke test (estágio 6) roda o seed duas vezes e uma compra completa, para que mudanças nas APIs quebrem o PR, e não o ambiente de quem testa. Os scripts entram no filtro `environment`.
- **Documentação:** seção "Dados de teste" no README da raiz.

Fora do escopo: dados gerados direto no banco ou por migração (passariam por fora das regras e da outbox); reservas de assentos numerados no `compra-teste.sh`, porque a API ainda não lista os ids dos assentos ao público (a US-22 trata o mapa ao vivo); dados de Emissão e de Telemetria além dos que a própria compra gera.

## Capabilities

### New Capabilities

(nenhuma)

### Modified Capabilities

- `ambiente-local`: requisito novo de dados de teste e de compra de teste, executados pelas APIs e verificados no smoke test.

## Impact

- Arquivos novos: `scripts/seed.sh`, `scripts/compra-teste.sh`, `scripts/seed/lib.sh`, `scripts/seed/eventos.json` e as imagens `scripts/seed/*.jpg`.
- `.github/workflows/ci.yml`: passos novos no smoke test e caminhos novos no filtro `environment`. A mudança no workflow aciona o filtro `pipeline`, então este PR roda o CI de todos os componentes.
- Nenhum serviço, contrato, migração ou configuração do Compose muda.
