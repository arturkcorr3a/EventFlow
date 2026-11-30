# Spec Delta

## MODIFIED Requirements

### Requirement: Execução só dos componentes alterados
A pipeline DEVE (MUST) executar os estágios por componente (cada serviço, o gateway e a SPA) apenas para os componentes cujos arquivos mudaram em relação à base da comparação, contando como arquivos do componente os de infraestrutura usados pelos seus testes, como o realm do Keycloak (`infra/keycloak/`) para o IAM. Uma mudança na definição da pipeline DEVE executar os estágios para todos os componentes.

#### Scenario: Mudança em um serviço
- **QUANDO** um PR altera apenas arquivos em `services/inventario/`
- **ENTÃO** os estágios por componente rodam só para `inventario`
- **E** os demais componentes não têm estágios executados

#### Scenario: Mudança na SPA e num serviço
- **QUANDO** um PR altera arquivos em `frontend/` e em `services/checkout/`
- **ENTÃO** os estágios por componente rodam para a SPA e para `checkout`

#### Scenario: PR só de documentação
- **QUANDO** um PR altera apenas arquivos em `docs/`
- **ENTÃO** nenhum estágio por componente é executado
- **E** o check `ci-ok` passa

#### Scenario: Mudança na definição da pipeline
- **QUANDO** um PR altera um arquivo em `.github/workflows/`
- **ENTÃO** os estágios por componente rodam para todos os componentes

#### Scenario: Mudança no realm do Keycloak
- **QUANDO** um PR altera apenas `infra/keycloak/eventflow-realm.json`
- **ENTÃO** os estágios por componente rodam só para `iam`, inclusive os testes de integração que sobem o Keycloak com esse realm
