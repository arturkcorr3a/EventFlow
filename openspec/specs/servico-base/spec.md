# servico-base Specification

## Purpose

Define o comportamento operacional que todo microsserviço de domínio do EventFlow (IAM, Inventário, Checkout, Emissão e Telemetria) oferece desde a criação: saúde, logs, configuração e migrações do próprio banco.

## Requirements

### Requirement: Endpoint de saúde
Cada serviço DEVE (MUST) expor `GET /actuator/health`, respondendo `200` com `status` `UP` quando o serviço e o seu banco estão operantes, e `503` com `status` `DOWN` quando o banco está inacessível.

#### Scenario: Serviço e banco operantes
- **QUANDO** o serviço está em execução e o seu banco PostgreSQL responde
- **ENTÃO** `GET /actuator/health` responde `200` com corpo JSON contendo `"status": "UP"`

#### Scenario: Banco inacessível
- **QUANDO** o serviço está em execução e o seu banco PostgreSQL para de responder
- **ENTÃO** `GET /actuator/health` responde `503` com corpo JSON contendo `"status": "DOWN"`

### Requirement: Exposição restrita do Actuator
Cada serviço DEVE (MUST) expor pela web apenas o endpoint de saúde do Actuator. Os demais endpoints de gestão (como `env`, `beans` e `configprops`) NÃO DEVEM ser acessíveis por HTTP.

#### Scenario: Endpoint de gestão não exposto
- **QUANDO** um cliente faz `GET /actuator/env` em qualquer serviço
- **ENTÃO** o serviço responde `404`

### Requirement: Logs estruturados
Cada serviço DEVE (MUST) escrever seus logs na saída padrão, uma entrada por linha, em JSON válido contendo no mínimo o instante, o nível, a mensagem e o nome do serviço.

#### Scenario: Log de inicialização em JSON
- **QUANDO** o serviço inicia
- **ENTÃO** cada linha de log emitida é um objeto JSON válido
- **E** o objeto contém o instante, o nível, a mensagem e o nome do serviço (por exemplo, `inventario`)

### Requirement: Configuração por variáveis de ambiente
Cada serviço DEVE (MUST) obter de variáveis de ambiente a porta HTTP e a URL, o usuário e a senha do seu banco. Na falta de uma variável obrigatória, o serviço DEVE recusar a inicialização indicando o nome da variável ausente.

#### Scenario: Conexão definida pelo ambiente
- **QUANDO** o serviço inicia com `DB_URL`, `DB_USER` e `DB_PASSWORD` apontando para um PostgreSQL acessível
- **ENTÃO** o serviço conecta nesse banco e responde em `/actuator/health` com `status` `UP`

#### Scenario: Variável obrigatória ausente
- **QUANDO** o serviço é iniciado sem a variável `DB_URL`
- **ENTÃO** a inicialização falha
- **E** a mensagem de erro cita `DB_URL`

### Requirement: Migrações do próprio banco
Cada serviço DEVE (MUST) aplicar, na inicialização, as migrações versionadas pendentes no seu próprio banco, começando por uma migração base. Se uma migração falhar, o serviço NÃO DEVE concluir a inicialização.

#### Scenario: Banco vazio recebe a migração base
- **QUANDO** o serviço inicia apontando para um banco sem migrações aplicadas
- **ENTÃO** a migração base é aplicada e registrada no histórico de migrações do banco

#### Scenario: Reinicialização sem migrações novas
- **QUANDO** o serviço reinicia apontando para um banco que já tem todas as migrações aplicadas
- **ENTÃO** nenhuma migração é reaplicada e o serviço inicia normalmente

#### Scenario: Migração com erro
- **QUANDO** uma migração pendente falha ao ser aplicada
- **ENTÃO** o serviço não conclui a inicialização e registra o erro no log
