# US-46 — Cobertura de testes unitários do domínio

## Why

Garantir a confiabilidade das regras de negócio do EventFlow
por meio de testes unitários das máquinas de estado das
entidades de domínio.

Conforme os critérios de aceitação da US-46, cada serviço
deve apresentar cobertura mínima de 70% nos seus pacotes
de domínio. A integração contínua deve impedir que alterações
reduzam a cobertura abaixo desse limite.

## What Changes

- Configurar uma ferramenta de cobertura de testes unitários,
  considerando exclusivamente os pacotes de domínio.
- Implementar e complementar os testes das máquinas de
  estado de Pedido, Evento, Reserva e Ingresso.
- Configurar a verificação de cobertura mínima de 70%
  individualmente para cada serviço.
- Integrar a geração e publicação dos relatórios de
  cobertura à pipeline de CI, conforme a US-10.4.
- Manter a cobertura mínima estabelecida durante R1 e R2.

## Capabilities

### New Capabilities

- `telemetria`: verificação automatizada e disponibilização
  dos relatórios de cobertura de testes do domínio.

### Modified Capabilities

Nenhuma.

## Impact

- Pacotes de domínio dos serviços de Pedido, Evento,
  Reserva e Ingresso.
- Configuração da ferramenta de build e testes.
- Suítes de testes unitários.
- Pipeline de integração contínua.

Não fazem parte do escopo desta US alterações nas regras
de negócio, criação de microsserviços ou implementação
de testes de integração.
