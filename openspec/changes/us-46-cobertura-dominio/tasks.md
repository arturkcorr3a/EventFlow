# Tasks — US-46

## 1. US-46.1 — Configurar a ferramenta de cobertura
filtrando os pacotes de domínio

- [ ] 1.1 Identificar a estrutura dos serviços e seus
  respectivos pacotes de domínio.
- [ ] 1.2 Identificar a ferramenta de build e os testes
  unitários existentes.
- [ ] 1.3 Configurar a ferramenta de cobertura de testes.
- [ ] 1.4 Restringir a análise aos pacotes de domínio
  de cada serviço.
- [ ] 1.5 Configurar a cobertura mínima de 70%
  individualmente por serviço.
- [ ] 1.6 Configurar a geração dos relatórios de cobertura.
- [ ] 1.7 Validar a execução local da ferramenta.
- [ ] 1.8 Validar o comportamento da verificação para
  coberturas inferiores, iguais e superiores a 70%.
- [ ] 1.9 Validar a falha da verificação quando não
  houver código de domínio mensurável.

## 2. US-46.2 — Completar testes das FSMs de Pedido,
Evento, Reserva e Ingresso

- [ ] 2.1 Analisar as máquinas de estado existentes.
- [ ] 2.2 Identificar estados, transições permitidas,
  transições proibidas e regras de negócio.
- [ ] 2.3 Implementar ou complementar os testes
  unitários da FSM de Pedido.
- [ ] 2.4 Implementar ou complementar os testes
  unitários da FSM de Evento.
- [ ] 2.5 Implementar ou complementar os testes
  unitários da FSM de Reserva.
- [ ] 2.6 Implementar ou complementar os testes
  unitários da FSM de Ingresso.
- [ ] 2.7 Validar o comportamento das entidades
  diante de transições inválidas.
- [ ] 2.8 Validar as regras temporais relacionadas
  à expiração de reservas.
- [ ] 2.9 Executar todos os testes unitários.
- [ ] 2.10 Verificar se todos os serviços atingem
  a cobertura mínima de 70% do domínio.

## 3. US-46.3 — Publicar o relatório na CI
(integra a US-10.4)

- [ ] 3.1 Identificar a configuração da pipeline
  de integração contínua existente.
- [ ] 3.2 Integrar a execução dos testes unitários
  à pipeline.
- [ ] 3.3 Integrar a geração dos relatórios de cobertura.
- [ ] 3.4 Configurar a falha da CI quando algum serviço
  apresentar cobertura inferior a 70%.
- [ ] 3.5 Configurar a publicação dos relatórios
  como artefatos da pipeline.
- [ ] 3.6 Garantir a publicação dos relatórios gerados
  mesmo quando a meta de cobertura não for atingida.
- [ ] 3.7 Validar a pipeline em cenários de sucesso
  e falha.
- [ ] 3.8 Configurar a verificação obrigatória no GitHub,
  conforme as permissões do repositório.
- [ ] 3.9 Documentar os comandos de execução dos testes
  e os caminhos dos relatórios.
- [ ] 3.10 Registrar as evidências de validação
  no Pull Request.
