## ADDED Requirements

### Requirement: Cobertura mínima de testes do domínio

O sistema SHALL garantir cobertura mínima de 70% nos
pacotes de domínio de cada serviço responsável por
Pedido, Evento, Reserva e Ingresso.

#### Scenario: Cobertura mínima atingida

- **WHEN** os testes unitários são executados
- **AND** todos os serviços apresentam cobertura
  de domínio igual ou superior a 70%
- **THEN** a verificação de cobertura deve ser aprovada

#### Scenario: Cobertura abaixo do limite mínimo

- **WHEN** os testes unitários são executados
- **AND** pelo menos um serviço apresenta cobertura
  de domínio inferior a 70%
- **THEN** a verificação de cobertura deve falhar
- **AND** o serviço que não atingiu a meta deve
  ser identificado

#### Scenario: Relatório de cobertura indisponível

- **WHEN** um serviço não possui relatório válido
  ou código de domínio mensurável
- **THEN** a verificação de cobertura deve falhar

### Requirement: Testes unitários das máquinas de estado

O sistema SHALL possuir testes unitários que validem
as máquinas de estado de Pedido, Evento, Reserva
e Ingresso, conforme suas especificações.

#### Scenario: Transição de estado válida

- **GIVEN** uma entidade em um estado válido
- **WHEN** uma operação correspondente a uma transição
  permitida é executada
- **AND** as condições da transição são satisfeitas
- **THEN** a entidade deve assumir o estado esperado
- **AND** as regras de negócio devem ser preservadas

#### Scenario: Transição de estado inválida

- **GIVEN** uma entidade em um estado válido
- **WHEN** uma transição não permitida é solicitada
- **THEN** a operação deve ser rejeitada conforme
  as regras de negócio
- **AND** o estado válido da entidade deve ser preservado

#### Scenario: Expiração de uma reserva

- **GIVEN** uma reserva temporária sem pagamento confirmado
- **WHEN** o prazo de 10 minutos é atingido
- **THEN** a regra de expiração deve ser aplicada
  conforme a especificação do domínio

### Requirement: Isolamento dos testes unitários

Os testes unitários SHALL validar as regras de negócio
do domínio sem depender de serviços externos.

#### Scenario: Execução isolada dos testes

- **WHEN** os testes unitários do domínio são executados
- **THEN** sua execução não deve depender de banco
  de dados, Kafka ou outros serviços externos

### Requirement: Verificação de cobertura na integração
contínua

A pipeline de integração contínua SHALL executar os
testes unitários e verificar automaticamente a cobertura
mínima de domínio de cada serviço.

#### Scenario: Pipeline com cobertura suficiente

- **WHEN** a pipeline de CI é executada
- **AND** todos os testes unitários são aprovados
- **AND** todos os serviços atingem cobertura mínima
  de 70%
- **THEN** a verificação de cobertura deve ser aprovada

#### Scenario: Pipeline com cobertura insuficiente

- **WHEN** a pipeline de CI é executada
- **AND** algum serviço apresenta cobertura inferior
  a 70%
- **THEN** a pipeline deve sinalizar falha na
  verificação de cobertura

### Requirement: Publicação dos relatórios de cobertura

A pipeline de CI SHALL disponibilizar os relatórios
de cobertura gerados para cada serviço.

#### Scenario: Publicação após execução bem-sucedida

- **WHEN** os testes unitários são executados com sucesso
- **AND** os relatórios de cobertura são gerados
- **THEN** os relatórios devem ser disponibilizados
  como artefatos da pipeline

#### Scenario: Publicação com cobertura insuficiente

- **WHEN** a verificação de cobertura identifica um
  serviço abaixo da meta estabelecida
- **THEN** os relatórios gerados devem permanecer
  disponíveis como artefatos
- **AND** a falha da verificação deve ser preservada
