# Spec Delta

## MODIFIED Requirements

### Requirement: Subida do ambiente completo
O ambiente DEVE (MUST) subir, com um único comando do Docker Compose a partir da raiz do repositório e de um arquivo `.env` copiado do exemplo, o PostgreSQL, o Redis, o Kafka, a UI de mensageria, o simulador de SMTP, o Keycloak, os serviços `iam`, `inventario`, `checkout`, `emissao` e `telemetria`, o simulador de gateway de pagamento, o API Gateway e a SPA.

#### Scenario: Subida a partir de um clone limpo
- **QUANDO** o desenvolvedor copia `.env.example` para `.env` e executa `docker compose up -d --wait` numa máquina sem volumes do projeto
- **ENTÃO** o comando termina com sucesso
- **E** todos os contêineres de longa duração estão em execução e saudáveis
- **E** os contêineres de inicialização terminaram com código de saída 0

#### Scenario: Componentes acessíveis pelo host
- **QUANDO** o ambiente está de pé
- **ENTÃO** a SPA, o API Gateway, a UI de mensageria, o simulador de SMTP, o simulador de pagamento e o console do Keycloak respondem nas portas do host documentadas no README

## ADDED Requirements

### Requirement: Simulador de pagamento independente na subida
O simulador de gateway de pagamento DEVE (MUST) subir sem dependências de subida, e nenhum contêiner DEVE depender dele para subir: o Checkout o chama pela rede interna e precisa tolerar que ele esteja fora. O healthcheck do simulador DEVE consultar `/actuator/health`, como os serviços.

#### Scenario: Simulador de pagamento sem dependências
- **QUANDO** a configuração do Compose é inspecionada (`docker compose config`)
- **ENTÃO** `simulador-pagamento` não declara dependências
- **E** nenhum contêiner declara dependência de `simulador-pagamento`

#### Scenario: Simulador de pagamento saudável
- **QUANDO** o ambiente está de pé
- **ENTÃO** o contêiner `simulador-pagamento` está `healthy`
- **E** `/actuator/health` responde `UP` na porta 8086 do host
