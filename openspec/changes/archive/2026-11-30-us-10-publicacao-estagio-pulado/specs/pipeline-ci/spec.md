# Spec Delta

## MODIFIED Requirements

### Requirement: Publicação das imagens após o merge
Depois que a validação de um push em `develop` passa, a pipeline DEVE (MUST) publicar no GitHub Container Registry a imagem de cada componente alterado, como `ghcr.io/arturkcorr3a/eventflow-<componente>`, com as tags `develop` e `sha-<commit abreviado>`. Estágios pulados por falta de mudança NÃO DEVEM impedir a publicação.

#### Scenario: Merge de um serviço
- **QUANDO** um PR que altera `services/iam/` é integrado em `develop` e a validação passa
- **ENTÃO** a imagem `ghcr.io/arturkcorr3a/eventflow-iam` é publicada com as tags `develop` e `sha-<commit abreviado>`

#### Scenario: Merge só da SPA
- **QUANDO** um PR que altera apenas `frontend/` é integrado em `develop` e a validação passa, com os testes de integração e o relatório de cobertura pulados
- **ENTÃO** a imagem `ghcr.io/arturkcorr3a/eventflow-frontend` é publicada com as tags `develop` e `sha-<commit abreviado>`

#### Scenario: Validação reprovada após o merge
- **QUANDO** a validação de um push em `develop` falha
- **ENTÃO** nenhuma imagem é publicada
