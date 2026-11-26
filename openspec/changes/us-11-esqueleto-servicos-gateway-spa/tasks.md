# Tasks

Os grupos 2 a 5 correspondem aos itens do checklist `Tasks` do cartão no Trello (US-11.1 a US-11.5), indicados entre parênteses.

## 1. Preparação

- [x] 1.1 Criar `.gitignore` na raiz (ignorando `target/`, `node_modules/`, `dist/`, `.env`, arquivos de IDE) e verificar com `git status` que nada gerado aparece após um build
- [x] 1.2 Criar `scripts/new-service.sh <name> <port>`, que copia `services/_template/` para `services/<nome>/`, substitui `__service__`, `__Service__` e `__port__` no conteúdo e nos caminhos e recusa um destino já existente; verificar gerando um serviço de teste num diretório temporário

## 2. Modelo de serviço (US-11.1 e US-11.5)

- [x] 2.1 Criar `services/_template/` com `pom.xml` (Spring Boot 4.1.3, Java 21, web, actuator, JDBC, PostgreSQL, Flyway), Maven Wrapper e classe principal; verificar que um serviço gerado compila com `./mvnw -B compile`
- [x] 2.2 Criar os pacotes `api`, `application`, `domain`, `persistence`, `messaging`, `workers` e `config` com `package-info.java`, e o teste ArchUnit das regras de dependência de D3; verificar que `./mvnw test` passa e que uma classe de `domain` importando Spring faz o teste falhar
- [x] 2.3 Configurar `application.yaml` com `DB_URL`, `DB_USER`, `DB_PASSWORD` sem padrão, `PORT` com padrão, Actuator expondo só `health` e logs `ecs`; criar `.env.example`; verificar com o teste que sobe sem `DB_URL` e espera erro citando a variável
- [x] 2.4 Adicionar `db/migration/V1__base.sql` (US-11.5) e os testes `*IT` com Testcontainers dos cenários de `servico-base` (health `UP`, health `503` com banco parado, `/actuator/env` → `404`, `V1` no histórico, segunda subida sem reaplicar, migração quebrada impede a subida, cada linha de log é JSON com `service.name`); verificar com `./mvnw verify` num serviço gerado
- [x] 2.5 Configurar no POM Spotless, Checkstyle, Failsafe e JaCoCo com a regra de 70% restrita ao pacote `domain`; verificar que `./mvnw -B spotless:check checkstyle:check verify` passa num serviço gerado
- [x] 2.6 Criar o `Dockerfile` multi-stage (Temurin 21, usuário não-root) e o `README.md` do modelo com variáveis, porta e comando `docker run` de PostgreSQL para desenvolvimento; verificar com `docker build` de um serviço gerado

## 3. Geração dos cinco serviços (US-11.2)

- [x] 3.1 Gerar `iam` (8081), `inventario` (8082), `checkout` (8083), `emissao` (8084) e `telemetria` (8085) com `scripts/new-service.sh`, preservando a descrição de cada `README.md` existente; verificar com `./mvnw -B spotless:check checkstyle:check verify` em cada um
- [x] 3.2 Verificar `docker build` da imagem de cada um dos cinco serviços
- [x] 3.3 Atualizar `services/README.md` com o modelo, o script gerador, a tabela de portas e bancos, a convenção de prefixo `/api/<servico>` nos controladores e a regra de que mudanças comuns passam pelo modelo e pelos cinco serviços

## 4. API Gateway (US-11.3)

- [x] 4.1 Criar `services/gateway/` com Spring Cloud Gateway reativo (Spring Cloud 2025.1.x), Maven Wrapper, Actuator só com `health`, logs `ecs` com nome `gateway`, plugins de qualidade e `.env.example`; verificar com `./mvnw -B compile`
- [x] 4.2 Configurar as rotas `/api/<servico>/**` e `/ws/**` com destinos em variáveis de ambiente, sem reescrita de caminho; verificar com teste de integração usando cinco WireMock (roteamento por prefixo, caminho e query preservados, `Authorization` e `Idempotency-Key` repassados, erro `409` repassado, `404` para caminho sem rota)
- [x] 4.3 Adicionar o teste de WebSocket com servidor de teste atrás de `/ws/**` e verificar que uma mensagem da Emissão chega ao cliente
- [x] 4.4 Implementar o filtro global que traduz erro de conexão em `503`; verificar com teste apontando um destino para porta fechada e conferindo que o corpo não traz endereço interno nem stack trace
- [x] 4.5 Configurar `globalcors` com `CORS_ALLOWED_ORIGINS` e `DedupeResponseHeader`; verificar com testes de preflight de origem permitida e de origem não permitida
- [x] 4.6 Adicionar teste de health `UP` e de log em JSON do gateway, `Dockerfile` e `README.md`; verificar com `./mvnw -B spotless:check checkstyle:check verify` e `docker build`

## 5. SPA (US-11.4)

- [x] 5.1 Criar o projeto Vite com React e TypeScript `strict` em `frontend/`, com ESLint (`typescript-eslint`, `react-hooks`), Vitest, Testing Library e scripts `dev`, `build`, `lint` e `test`; verificar com `npm run lint` e `npm run build`
- [x] 5.2 Implementar o cliente HTTP em `src/api/` (URL base de `VITE_API_URL`, JSON, cabeçalhos por chamada, `ApiError`, `NetworkError`) e criar `.env.example`; verificar com testes Vitest dos cenários de "Cliente HTTP para o gateway" e "Erros do cliente HTTP"
- [x] 5.3 Implementar o layout comum, as rotas iniciais com páginas provisórias e a página não encontrada; verificar com testes Vitest dos cenários de "Rotas iniciais", "Rota inexistente na SPA" e "Layout comum"
- [x] 5.4 Criar o `Dockerfile` (build Node, execução Nginx com fallback para `index.html`, `VITE_API_URL` como argumento de build) e atualizar `frontend/README.md`; verificar com `docker build` e abrindo uma rota interna direto no contêiner

## 6. Documentação e verificação integrada

- [x] 6.1 Atualizar `docs/arquitetura-c4.md` (seção 4.1: gateway em `services/gateway/` com Spring Cloud Gateway e SPA em React; seção 9: esqueleto implementado), `docs/pipeline-desenvolvimento.md` (seção 6) e `docs/processo-desenvolvimento-ia.md` (seção 7: `context` do OpenSpec preenchido); verificar que os links relativos abrem
- [x] 6.2 Verificação ponta a ponta local: subir um PostgreSQL, o Inventário, o gateway e a SPA (`npm run dev`), e conferir que uma chamada da SPA a `/api/inventario/...` atravessa o gateway (CORS aceito, resposta `404` do próprio Inventário, por ainda não haver controlador) e que o health de cada um responde `UP`
- [x] 6.3 Rodar `openspec validate us-11-esqueleto-servicos-gateway-spa --strict` e verificar que a mudança é válida

## Workflow follow-up

- Abrir o PR `chore: US-11 criar esqueleto dos servicos, gateway e SPA` para `develop`, com o template do repositório, e colocar a etiqueta **Em revisão** no cartão.
- Marcar US-11.1 a US-11.5 no checklist do Trello conforme os grupos forem concluídos.
- Após o merge, arquivar a mudança com `/opsx:archive` e registrar o PR no cartão.
