# Design — US-46

## Context

O EventFlow possui regras de negócio relacionadas ao
gerenciamento de eventos, pedidos, reservas e ingressos.

A cobertura de testes unitários dessas regras é necessária
para garantir o comportamento esperado das máquinas de
estado e prevenir regressões durante o desenvolvimento.

A US-46 estabelece uma cobertura mínima de 70% nos
pacotes de domínio de cada serviço e determina que a
pipeline de CI falhe quando essa meta não for atingida.

## Goals / Non-Goals

### Goals

- Garantir cobertura mínima de 70% do domínio de cada
  serviço.
- Validar as transições das máquinas de estado.
- Verificar transições válidas e inválidas.
- Garantir o cumprimento das regras de negócio.
- Automatizar a verificação da cobertura na CI.
- Disponibilizar relatórios de cobertura por serviço.

### Non-Goals

- Alterar as regras de negócio existentes.
- Implementar novos microsserviços.
- Implementar testes de integração ou de carga.
- Exigir cobertura de componentes de infraestrutura,
  controllers ou configurações.

## Decisions

### 1. Ferramenta de cobertura

A ferramenta de cobertura deverá ser compatível com a
linguagem e o sistema de build utilizados pelo projeto.

Caso seja utilizado Java com Maven, será adotado o JaCoCo
em conjunto com JUnit 5, após confirmação de compatibilidade.

A configuração deverá considerar exclusivamente o código
de produção dos pacotes de domínio.

### 2. Métrica de cobertura

Será proposta a cobertura de linhas como métrica principal,
com limite mínimo de 70% por serviço.

A cobertura de branches também deverá ser disponibilizada
nos relatórios, quando suportada pela ferramenta.

A cobertura deverá ser calculada individualmente para
cada serviço, não sendo permitido utilizar a média geral
como substituição da meta individual.

A ausência de código de domínio mensurável ou de um
relatório válido deverá resultar em falha da verificação.

### 3. Estratégia de testes unitários

Os testes deverão seguir o padrão Arrange, Act, Assert
(AAA), garantindo organização e clareza.

Deverão ser contemplados:

- Transições válidas entre estados.
- Transições inválidas entre estados.
- Estados iniciais e terminais.
- Validação das regras de negócio.
- Preservação do estado após operações inválidas.
- Condições de limite e expiração de reservas.

Os testes deverão ser independentes, determinísticos e
executáveis sem dependência de banco de dados, Kafka
ou outros serviços externos.

Testes relacionados à expiração de reservas deverão
utilizar um relógio controlável, quando aplicável,
evitando esperas reais durante a execução.

### 4. Máquinas de estado

As máquinas de estado deverão ser testadas conforme
as especificações aprovadas e as implementações existentes.

#### Pedido

Validar o comportamento dos estados Criado, Reservado,
Aguardando, Pago e Expirado, considerando exclusivamente
as transições permitidas pelo domínio.

#### Evento

Validar as transições de estado e as restrições definidas
pelas regras de negócio do serviço de eventos.

#### Reserva

Validar as transições de estado, a expiração após
10 minutos e as regras de cancelamento e liberação
de assentos.

#### Ingresso

Validar as transições de estado e as regras relacionadas
à emissão de ingressos após a confirmação do pagamento.

### 5. Integração contínua

A pipeline de CI deverá:

- Executar os testes unitários.
- Gerar os relatórios de cobertura.
- Verificar a cobertura mínima de cada serviço.
- Falhar quando algum serviço apresentar cobertura
  inferior a 70%.
- Publicar os relatórios gerados como artefatos,
  inclusive quando a verificação de cobertura falhar.

A implementação deverá ser integrada à pipeline
definida pela US-10.4, respeitando o processo de
gerenciamento de configuração do projeto.

## Risks / Trade-offs

- A cobertura de código, isoladamente, não garante
  a qualidade dos testes.
- Testes dependentes de tempo real podem apresentar
  resultados inconsistentes.
- Alterações nas regras de negócio podem exigir
  atualização dos testes existentes.
- O bloqueio de merge depende da configuração das
  verificações obrigatórias no GitHub.

## Open Questions

- Confirmar a ferramenta de cobertura compatível com
  a stack implementada.
- Confirmar a métrica de cobertura com o grupo.
- Identificar os pacotes de domínio de cada serviço.
- Identificar as transições previstas nas especificações
  das máquinas de estado.
- Verificar a configuração existente da CI da US-10.4.
