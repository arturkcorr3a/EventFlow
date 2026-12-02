# Spec Delta

## MODIFIED Requirements

### Requirement: Testes de integração com Testcontainers
Para cada serviço de domínio alterado, a pipeline DEVE (MUST) executar os testes de integração com contêineres reais, em paralelo aos testes unitários, e reprovar o serviço quando algum falhar. O gateway, o simulador de pagamento e a SPA não têm testes de integração com contêineres e não passam por este estágio.

#### Scenario: Integração com PostgreSQL real
- **QUANDO** um PR altera um serviço de domínio
- **ENTÃO** os testes de integração desse serviço sobem um PostgreSQL real em contêiner e são executados

#### Scenario: Teste de integração falhando
- **QUANDO** um PR faz um teste de integração de um serviço falhar
- **ENTÃO** o estágio de testes de integração desse serviço falha
- **E** o relatório dos testes fica disponível como artefato da execução

#### Scenario: Simulador de pagamento sem estágio de integração
- **QUANDO** um PR altera apenas arquivos em `services/simulador-pagamento/`
- **ENTÃO** lint, compilação, testes unitários e imagem rodam para `simulador-pagamento`
- **E** o estágio de testes de integração não é executado

## ADDED Requirements

### Requirement: Gate de cobertura do simulador de pagamento
A pipeline DEVE (MUST) aplicar ao simulador de pagamento o mesmo gate de 70% de linhas cobertas no seu pacote `domain` (`br.pucrs.eventflow.simulador.domain`), e o relatório de cobertura DEVE mostrar a cobertura desse pacote, embora o nome do componente seja `simulador-pagamento`.

#### Scenario: Gate aplicado ao simulador
- **QUANDO** um PR altera o simulador de pagamento
- **ENTÃO** o estágio de testes unitários de `simulador-pagamento` executa o gate de cobertura do pacote `domain`

#### Scenario: Relatório com o pacote do simulador
- **QUANDO** o relatório de cobertura inclui `simulador-pagamento`
- **ENTÃO** a coluna de domínio mostra a cobertura do pacote `br.pucrs.eventflow.simulador.domain`
- **E** não aparece como serviço sem código de domínio
