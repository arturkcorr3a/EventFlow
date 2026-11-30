# Spec Delta

## ADDED Requirements

### Requirement: Smoke test do ambiente completo
A pipeline DEVE (MUST) subir o ambiente completo do `docker-compose.yml`, a partir do `.env.example` e com as imagens do commit validado, e executar as verificações de leitura do `scripts/check-environment.sh`. O estágio DEVE falhar quando algum contêiner não fica saudável ou alguma verificação falha, deixando o estado e os logs dos contêineres disponíveis. Nenhuma imagem DEVE ser publicada após o merge sem esse estágio passar.

#### Scenario: Ambiente sobe saudável
- **QUANDO** um PR altera um componente e os estágios anteriores passam
- **ENTÃO** o ambiente completo sobe com as imagens construídas a partir do PR
- **E** as verificações do `scripts/check-environment.sh` passam
- **E** o estágio de smoke test passa

#### Scenario: Contêiner não fica saudável
- **QUANDO** um PR deixa um contêiner do `docker-compose.yml` sem ficar saudável
- **ENTÃO** o estágio de smoke test falha
- **E** o check `ci-ok` falha
- **E** o estado e os logs dos contêineres ficam disponíveis como artefato da execução

#### Scenario: Smoke test reprovado após o merge
- **QUANDO** o estágio de smoke test falha num push em `develop`
- **ENTÃO** nenhuma imagem é publicada

### Requirement: Execução do smoke test
A pipeline DEVE (MUST) executar o smoke test uma vez por execução quando algum componente mudou ou quando mudou a definição do ambiente (`docker-compose.yml`, `.env.example`, `infra/` ou `scripts/check-environment.sh`), e só depois que os estágios por componente passaram.

#### Scenario: Mudança só no ambiente
- **QUANDO** um PR altera apenas o `docker-compose.yml`
- **ENTÃO** nenhum estágio por componente é executado
- **E** o estágio de smoke test é executado

#### Scenario: PR só de documentação
- **QUANDO** um PR altera apenas arquivos em `docs/`
- **ENTÃO** o estágio de smoke test não é executado

#### Scenario: Estágio anterior reprovado
- **QUANDO** os testes de um componente alterado falham num PR
- **ENTÃO** o estágio de smoke test não é executado
- **E** o check `ci-ok` falha
