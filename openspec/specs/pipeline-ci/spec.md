# pipeline-ci Specification

## Purpose

Define as verificações automáticas a que todo Pull Request e toda integração do EventFlow são submetidos no GitHub Actions, e a publicação das imagens Docker depois do merge em `develop` e nas entregas marcadas com tag.

## Requirements

### Requirement: Gatilhos da pipeline
A pipeline de CI DEVE (MUST) executar a validação a cada PR aberto, atualizado ou reaberto com destino `develop` ou `main`, e a cada push em `develop`. Push em outras branches NÃO DEVE disparar a pipeline.

#### Scenario: PR para develop
- **QUANDO** um integrante abre um PR de uma branch de tarefa para `develop`
- **ENTÃO** a pipeline executa a validação sobre o código do PR

#### Scenario: Novo commit no PR
- **QUANDO** um novo commit é enviado à branch de um PR aberto para `develop`
- **ENTÃO** a pipeline executa a validação de novo sobre o commit mais recente

#### Scenario: PR de entrega para main
- **QUANDO** um integrante abre um PR de `develop` para `main`
- **ENTÃO** a pipeline executa a validação sem publicar imagens

#### Scenario: Merge em develop
- **QUANDO** um PR é integrado em `develop` por squash merge
- **ENTÃO** a pipeline executa a validação sobre o commit resultante em `develop`

#### Scenario: Push numa branch de tarefa sem PR
- **QUANDO** um integrante envia commits a uma branch de tarefa que não tem PR aberto
- **ENTÃO** a pipeline não é executada

### Requirement: Validação do título do PR
A pipeline DEVE (MUST) rejeitar um PR para `develop` cujo título não siga o formato `tipo: US-nn descricao`, com `tipo` entre `feat`, `fix`, `docs`, `test`, `refactor` e `chore`, porque o título vira a mensagem do squash. Editar o título DEVE disparar a verificação de novo.

#### Scenario: Título no formato
- **QUANDO** um PR para `develop` tem o título `chore: US-10 criar pipeline de CI`
- **ENTÃO** a verificação do título passa

#### Scenario: Título fora do formato
- **QUANDO** um PR para `develop` tem o título `Pipeline de CI`
- **ENTÃO** a verificação do título falha
- **E** a mensagem de erro mostra o formato esperado

#### Scenario: Título corrigido
- **QUANDO** o autor edita o título de um PR reprovado para um título no formato
- **ENTÃO** a verificação do título é executada de novo e passa

#### Scenario: PR de entrega não tem o título validado
- **QUANDO** um PR de `develop` para `main` tem um título fora do formato de tarefa
- **ENTÃO** a verificação do título não reprova o PR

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

### Requirement: Lint e compilação
Para cada componente alterado, a pipeline DEVE (MUST) verificar formatação e estilo e compilar o código, e DEVE reprovar o componente quando houver violação de lint ou erro de compilação. Os testes de um componente só DEVEM rodar depois que lint e compilação passarem.

#### Scenario: Código fora da formatação
- **QUANDO** um PR altera uma classe Java de um serviço deixando-a fora do padrão do formatador
- **ENTÃO** o estágio de lint desse serviço falha
- **E** os testes desse serviço não são executados

#### Scenario: Violação do ESLint na SPA
- **QUANDO** um PR introduz na SPA um código que viola uma regra do ESLint
- **ENTÃO** o estágio de lint da SPA falha

#### Scenario: Erro de compilação
- **QUANDO** um PR introduz um erro de compilação num serviço ou um erro de tipos na SPA
- **ENTÃO** o estágio de compilação desse componente falha

### Requirement: Testes unitários
Para cada componente alterado, a pipeline DEVE (MUST) executar os testes unitários e reprovar o componente quando algum falhar. Os relatórios dos testes DEVEM ficar disponíveis como artefato da execução, inclusive quando os testes falham.

#### Scenario: Teste unitário falhando
- **QUANDO** um PR faz um teste unitário de um serviço falhar
- **ENTÃO** o estágio de testes unitários desse serviço falha
- **E** o relatório dos testes fica disponível como artefato da execução

#### Scenario: Testes da SPA
- **QUANDO** um PR altera a SPA e um teste do Vitest falha
- **ENTÃO** o estágio de testes unitários da SPA falha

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

### Requirement: Gate de cobertura do domínio
A pipeline DEVE (MUST) reprovar um serviço de domínio cuja cobertura de linhas pelos testes unitários no pacote `domain` fique abaixo de 70%.

#### Scenario: Cobertura abaixo do mínimo
- **QUANDO** um PR deixa o pacote `domain` de um serviço com menos de 70% das linhas cobertas pelos testes unitários
- **ENTÃO** o estágio de testes unitários desse serviço falha
- **E** a mensagem indica que a cobertura do domínio ficou abaixo do mínimo

#### Scenario: Cobertura no mínimo ou acima
- **QUANDO** um PR deixa o pacote `domain` de um serviço com 70% ou mais das linhas cobertas
- **ENTÃO** o gate de cobertura desse serviço passa

### Requirement: Relatório de cobertura
A pipeline DEVE (MUST) publicar, a cada execução com testes de serviços, um relatório com a cobertura de linhas do pacote `domain` e a total de cada serviço testado, indicando se o gate passou. O relatório DEVE aparecer no resumo da execução e, em PRs, num único comentário do PR atualizado a cada execução.

#### Scenario: Resumo da execução
- **QUANDO** a pipeline executa os testes unitários de um ou mais serviços
- **ENTÃO** o resumo da execução mostra, para cada serviço testado, a cobertura do domínio, a cobertura total e o resultado do gate

#### Scenario: Comentário no PR
- **QUANDO** a pipeline executa os testes de serviços num PR pela primeira vez
- **ENTÃO** o PR recebe um comentário com o relatório de cobertura

#### Scenario: Comentário atualizado
- **QUANDO** a pipeline executa de novo no mesmo PR
- **ENTÃO** o comentário existente é atualizado com o novo relatório
- **E** o PR não recebe um segundo comentário de cobertura

#### Scenario: Relatório mesmo com o gate reprovado
- **QUANDO** o gate de cobertura de um serviço falha
- **ENTÃO** o relatório é publicado mesmo assim e marca esse serviço como reprovado

### Requirement: Build das imagens
Para cada componente alterado, a pipeline DEVE (MUST) construir a imagem Docker a partir do Dockerfile do componente, depois que os seus testes passarem, e reprovar o componente quando o build falhar. Em PRs, as imagens NÃO DEVEM ser publicadas.

#### Scenario: Build da imagem no PR
- **QUANDO** os testes de um componente alterado passam num PR
- **ENTÃO** a imagem Docker desse componente é construída
- **E** a imagem não é enviada a nenhum registro

#### Scenario: Falha no build da imagem
- **QUANDO** um PR quebra o Dockerfile de um componente
- **ENTÃO** o estágio de build da imagem desse componente falha

### Requirement: Check agregador ci-ok
A pipeline DEVE (MUST) produzir um único check `ci-ok`, que passa quando todos os estágios aplicáveis passaram ou foram pulados por falta de mudança, e falha quando qualquer estágio falhou ou foi cancelado.

#### Scenario: Todos os estágios passam
- **QUANDO** todos os estágios executados num PR passam
- **ENTÃO** o check `ci-ok` passa

#### Scenario: Um estágio falha
- **QUANDO** qualquer estágio de qualquer componente falha num PR
- **ENTÃO** o check `ci-ok` falha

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

### Requirement: Publicação de uma entrega
Ao receber uma tag `pacote-N-vM` num commit de `main`, a pipeline DEVE (MUST) publicar no GHCR as imagens de todos os componentes com a tag da entrega e criar a GitHub Release dessa tag com o texto da tag anotada. Uma tag fora de `main` NÃO DEVE gerar publicação.

#### Scenario: Tag de entrega em main
- **QUANDO** a tag anotada `pacote-2-v1` é enviada apontando para um commit de `main`
- **ENTÃO** as imagens de todos os componentes são publicadas com a tag `pacote-2-v1`
- **E** é criada a GitHub Release `pacote-2-v1` com o texto da tag

#### Scenario: Tag fora de main
- **QUANDO** uma tag `pacote-*` é enviada apontando para um commit que não está em `main`
- **ENTÃO** a publicação falha sem enviar imagens nem criar a Release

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

### Requirement: Gate de cobertura do simulador de pagamento
A pipeline DEVE (MUST) aplicar ao simulador de pagamento o mesmo gate de 70% de linhas cobertas no seu pacote `domain` (`br.pucrs.eventflow.simulador.domain`), e o relatório de cobertura DEVE mostrar a cobertura desse pacote, embora o nome do componente seja `simulador-pagamento`.

#### Scenario: Gate aplicado ao simulador
- **QUANDO** um PR altera o simulador de pagamento
- **ENTÃO** o estágio de testes unitários de `simulador-pagamento` executa o gate de cobertura do pacote `domain`

#### Scenario: Relatório com o pacote do simulador
- **QUANDO** o relatório de cobertura inclui `simulador-pagamento`
- **ENTÃO** a coluna de domínio mostra a cobertura do pacote `br.pucrs.eventflow.simulador.domain`
- **E** não aparece como serviço sem código de domínio
