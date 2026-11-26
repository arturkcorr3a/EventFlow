# Design

## Context

Motivação e escopo em `proposal.md`. O repositório tem hoje só a estrutura de pastas da US-08 (`services/<nome>/README.md`, `frontend/README.md`, `infra/README.md`). Não há `docker-compose.yml` (US-09) nem workflows (US-10), então o esqueleto precisa ser verificável sem eles: os testes de integração sobem o PostgreSQL com Testcontainers, e a execução local usa um PostgreSQL apontado por variáveis de ambiente.

Restrições vindas dos documentos:

- `arquitetura-c4.md` (seção 5): camadas `api`, `application`, `domain`, `persistence`, `messaging` e `workers`; um banco por serviço; o gateway roteia `/api/<servico>/**` e `/ws/**` (este para a Emissão).
- `pipeline-desenvolvimento.md`: Maven com `./mvnw`, Spotless e Checkstyle, JUnit 5, Testcontainers, JaCoCo com mínimo de 70% no pacote de domínio, Dockerfile multi-stage por serviço e smoke test em `/actuator/health`; `npm run lint` e `npm run build` na SPA.
- Ambiente local: Java 21, Maven 3.9, Node 24, Docker 29.

## Goals / Non-Goals

**Goals:**

- Um modelo de serviço do qual os cinco serviços saem idênticos, a menos do nome, da porta e do banco.
- Cada serviço, o gateway e a SPA compilam, passam no lint e nos testes, e geram imagem Docker localmente.
- Deixar no lugar o que a US-09 e a US-10 vão consumir: health checks, Dockerfiles, plugins de lint, teste e cobertura.

**Non-Goals:**

- Controladores, entidades e tabelas de domínio, inclusive `OUTBOX`, `EVENTO_PROCESSADO` e `CHAVE_IDEMPOTENCIA`.
- Spring Security, validação de JWT no gateway ou nos serviços, Keycloak (US-13/14).
- Clientes Kafka e Redis.
- `docker-compose.yml` e workflows do GitHub Actions.
- Telas reais da SPA e identidade visual do Figma.
- Rastreamento distribuído (trace id entre gateway e serviços); fica para o painel operacional (US-44).

## Decisions

### D1. Modelo com marcadores e script gerador

O modelo fica em `services/_template/` com marcadores (`__service__`, `__Service__`, `__port__`) no conteúdo e nos nomes de diretório. `scripts/new-service.sh <name> <port>` copia o modelo para `services/<nome>/`, substitui os marcadores e renomeia o pacote. Os cinco serviços são gerados por esse script e versionados como projetos normais.

Alternativas consideradas:

- **POM pai ou projeto multi-módulo Maven:** reduz duplicação, mas acopla o build dos serviços e contraria o "projeto independente por serviço, com build e Dockerfile próprios" de `services/README.md`. O Dockerfile de cada serviço teria que enxergar o POM pai.
- **Modelo como projeto compilável (`services/modelo`):** dá para testar o modelo diretamente, mas cria um sétimo projeto para lint, CI e manutenção, sem ir para produção.
- **Gerar cada serviço à mão pelo Spring Initializr:** os cinco divergem logo de início.

Consequência: uma mudança comum futura (por exemplo, a versão do Spring Boot) é aplicada no modelo e nos cinco serviços. Com cinco serviços isso é aceitável e fica registrado em `services/README.md`.

### D2. Coordenadas, versões e portas

- `groupId` `br.pucrs.eventflow`, `artifactId` `eventflow-<servico>`, pacote raiz `br.pucrs.eventflow.<servico>`.
- Spring Boot 4.1.3 e Spring Cloud 2025.1.x (compatível com Boot >= 4.0 e < 4.2). A 4.2.0 saiu agora e a Spring Cloud 2026.0 acompanha; preferimos a linha 4.1, já estabilizada. O upgrade é uma mudança separada.
- Java 21, Maven Wrapper em cada projeto.

| Componente | Porta padrão | Banco |
|---|---|---|
| gateway | 8080 | — |
| iam | 8081 | `iam_db` |
| inventario | 8082 | `inventario_db` |
| checkout | 8083 | `checkout_db` |
| emissao | 8084 | `emissao_db` |
| telemetria | 8085 | `telemetria_db` |
| SPA (Vite, dev) | 5173 | — |

### D3. Camadas e regra de dependência

Pacotes sob `br.pucrs.eventflow.<servico>`:

| Pacote | Papel (hexagonal) |
|---|---|
| `api` | Adaptador de entrada HTTP/WebSocket: controladores, DTOs, tratamento de erros |
| `application` | Casos de uso e portas de saída (interfaces para repositórios, publicadores e clientes externos) |
| `domain` | Entidades, objetos de valor e máquinas de estado, em Java puro |
| `persistence` | Adaptadores de saída para PostgreSQL (e Redis, quando houver) |
| `messaging` | Consumidores e produtores Kafka |
| `workers` | Tarefas agendadas (relay do Outbox, expiração) |
| `config` | Configuração do Spring |

Cada pacote tem um `package-info.java` descrevendo seu papel. Um teste ArchUnit fixa as regras: `domain` não depende de nenhum outro pacote do serviço nem de `org.springframework..` ou `jakarta.persistence..`; `application` depende só de `domain`; os adaptadores (`api`, `persistence`, `messaging`, `workers`) não dependem uns dos outros. Com os pacotes ainda vazios, as regras usam `allowEmptyShould(true)` e passam a valer de fato quando o código chegar.

Isso atende ao critério 1 (camadas de borda, casos de uso, domínio e repositório) sem colocar nos serviços código fictício que depois teria de ser apagado.

### D4. Caminhos preservados pelo gateway

O gateway não reescreve caminhos: `/api/inventario/eventos` chega ao Inventário como `/api/inventario/eventos`. Os controladores de cada serviço declaram o prefixo `/api/<servico>`.

Alternativa: remover o prefixo no gateway (`StripPrefix`). Foi descartada porque a mesma URL passaria a ter duas formas, uma de fora e outra de dentro, o que confunde logs e as chamadas entre serviços (o Checkout chama o Inventário direto, sem passar pelo gateway). Usar `server.servlet.context-path` também foi descartado, porque moveria o health para `/api/<servico>/actuator/health`, e a pipeline espera `/actuator/health`.

### D5. Saúde, Actuator e configuração

- `management.endpoints.web.exposure.include=health`, com `show-details: never`. O indicador do DataSource já incluído pelo Boot faz o health ir a `DOWN` (503) quando o banco cai.
- `application.yaml` usa `${DB_URL}`, `${DB_USER}` e `${DB_PASSWORD}` sem valor padrão e `server.port: ${PORT:<porta padrão>}`. O Spring Boot mantém um placeholder sem valor como texto literal, e o erro resultante ("'url' must start with jdbc") não cita a variável. Por isso, `config.RequiredEnvironmentVariables` (um `BeanFactoryPostProcessor`, que roda antes de qualquer bean) recusa a subida listando as variáveis ausentes.
- Cada projeto tem um `.env.example` com valores fictícios. Nada de segredos no repositório.

### D6. Logs estruturados nativos do Spring Boot

`logging.structured.format.console=ecs`, com `spring.application.name=<servico>`. O formato ECS traz `@timestamp`, `log.level`, `message` e `service.name` sem dependência extra (Logstash encoder dispensado). O gateway usa a mesma configuração com o nome `gateway`.

### D7. Flyway com migração base

`spring-boot-starter-flyway` e `flyway-database-postgresql`; migrações em `src/main/resources/db/migration`. A `V1__base.sql` não cria objetos de domínio: só inaugura o histórico do Flyway (`flyway_schema_history`) para que as próximas histórias comecem em `V2`. Os bancos `<servico>_db` são criados fora do serviço (Testcontainers nos testes; US-09 no Compose).

### D8. Gateway com Spring Cloud Gateway reativo

Usamos `spring-cloud-starter-gateway-server-webflux` (reativo), não a variante Server MVC, porque o proxy de WebSocket (`/ws/**`) é suportado na reativa. As rotas ficam em `application.yaml`, com destino em variáveis de ambiente (`IAM_URL`, `INVENTARIO_URL`, `CHECKOUT_URL`, `EMISSAO_URL`, `TELEMETRIA_URL`, com padrão `http://localhost:<porta>`). A rota `/ws/**` aponta para `EMISSAO_URL`; o filtro de WebSocket do gateway troca `http` por `ws` quando a requisição tem `Upgrade: websocket`.

- **CORS:** `globalcors` aplicado a `/**`, origens em `CORS_ALLOWED_ORIGINS` (lista separada por vírgula, padrão `http://localhost:5173`), métodos `GET, POST, PUT, PATCH, DELETE, OPTIONS`, cabeçalhos `Authorization, Content-Type, Idempotency-Key`, sem credenciais (o JWT vai no cabeçalho, não em cookie). Os serviços não configuram CORS, e o gateway aplica `DedupeResponseHeader` aos cabeçalhos `Access-Control-*` por precaução.
- **Serviço indisponível:** por padrão uma conexão recusada vira `500`. Um filtro global traduz erros de conexão (`ConnectException` e timeout de conexão) em `503`. O corpo de erro padrão do Boot já omite mensagem e stack trace.
- **Rota inexistente:** sem rota casada, o gateway responde `404` por padrão.

### D9. SPA: Vite, React Router e cliente sobre `fetch`

- Vite com React e TypeScript (`strict`). Estrutura: `src/app/` (roteador e layout), `src/pages/` (páginas provisórias), `src/api/` (cliente HTTP).
- React Router com `createBrowserRouter`: uma rota raiz com o layout (`<Outlet>`) e as rotas filhas da spec, incluindo a rota coringa da página não encontrada.
- Cliente HTTP próprio sobre `fetch`, sem axios: `request<T>(caminho, { method, body, headers })`, com URL base em `import.meta.env.VITE_API_URL`, serialização JSON e as classes `ApiError` (status e corpo) e `NetworkError`. Interceptores do axios não fazem falta agora; quando a US-13 trouxer o token, o cliente ganha um provedor de cabeçalhos.
- Vitest, Testing Library e jsdom para os testes; ESLint com `typescript-eslint` e `eslint-plugin-react-hooks`. Scripts: `dev`, `build`, `lint`, `test`.
- Estilo mínimo em CSS puro. A identidade visual do Figma fica para as histórias de tela.

### D10. Qualidade e build no modelo

O POM do modelo já traz Spotless (google-java-format), Checkstyle (`google_checks.xml`, falhando a partir de *warning*), Surefire para unitários, Failsafe para `*IT` e JaCoCo com regra de 70% de linhas restrita a `br.pucrs.eventflow.<servico>.domain`. Assim a US-10 só precisa chamar `./mvnw verify`, sem editar seis POMs. O gateway recebe os mesmos plugins, sem a regra de domínio.

Dockerfiles multi-stage: build com imagem Maven e Temurin 21 e execução em `eclipse-temurin:21-jre` com usuário não-root, nos serviços e no gateway. Na SPA, build com Node e execução em Nginx, com fallback para `index.html` (necessário para abrir rotas diretamente) e `VITE_API_URL` como argumento de build.

### D11. Estratégia de testes por cenário

| Spec | Como os cenários viram testes |
|---|---|
| `servico-base` | `*IT` com Testcontainers PostgreSQL: health `UP`; health `503` após parar o contêiner; `/actuator/env` → `404`; `V1` registrada no histórico do Flyway; segunda subida sem reaplicar; migração quebrada (local de teste via `spring.flyway.locations`) impede a subida. Teste sem Docker: subida sem `DB_URL` falha citando a variável. Logs: captura da saída e parse de cada linha como JSON. Regras de camada com ArchUnit. |
| `api-gateway` | Teste de integração com cinco servidores WireMock (um por serviço) para roteamento, preservação de caminho, query, cabeçalhos e corpo, e repasse de erro; servidor WebSocket de teste para `/ws/**`; porta fechada para o `503`; requisições `OPTIONS` para CORS; caminho desconhecido para o `404`. |
| `spa-base` | Vitest com Testing Library: renderização das rotas com `createMemoryRouter`, página não encontrada, layout presente e navegação por link sem recarregar o documento; cliente HTTP com `fetch` simulado para URL base, cabeçalhos, JSON, `ApiError` e `NetworkError`. |

Cada serviço gerado roda os mesmos testes, porque saem do modelo com o nome trocado.

### D12. Idioma dos nomes no código

Só os termos de domínio ficam em português, alinhados ao modelo de dados (`Reserva`, `Pedido`, `Ingresso`, os nomes dos módulos e as rotas `/api/<servico>/...`). Todo o resto do código fica em inglês: classes técnicas, métodos, variáveis, testes, comentários e mensagens de log e de erro. Assim, `ReservaRepository`, `PedidoController`, `RequiredEnvironmentVariables` e, na SPA, `CatalogoPage`. Os textos exibidos ao usuário e a documentação continuam em português.

Alternativas consideradas: tudo em português, que mistura com os nomes do framework e esbarra no Checkstyle (artigos "A" e "E" viram abreviações), e tudo em inglês, que descola o código do modelo de dados e dos documentos.

## Risks / Trade-offs

- [Propriedades renomeadas no Spring Boot 4 e no Spring Cloud Gateway 2025 (por exemplo, o prefixo `spring.cloud.gateway.server.webflux.*`)] → Versões fixadas no POM e cobertas pelos testes de integração. Erro de nome de propriedade aparece como teste falhando, não em produção.
- [Duplicação de configuração entre os cinco serviços (D1)] → O modelo é a referência; mudanças comuns passam por ele e pelos cinco serviços no mesmo PR, como registrado em `services/README.md`.
- [Testes de integração exigem Docker] → Já é premissa da pipeline (Testcontainers). Os unitários e o ArchUnit rodam sem Docker.
- [Sem Compose até a US-09, subir tudo localmente é manual] → O README de cada serviço traz um `docker run` de PostgreSQL e as variáveis necessárias. O gateway e a SPA sobem sem banco.
- [Rotas da SPA podem não bater com o mapa de navegação do Figma] → As páginas são provisórias; as histórias de tela ajustam nomes e caminhos.
- [O processo de IA atribui a SPA ao Antigravity] → Este esqueleto pode ser feito por qualquer agente. As telas seguem com o Antigravity, sobre a mesma estrutura.
- [Migração `V1` sem objetos pode parecer vazia] → É intencional (decisão do grupo na US-11). As tabelas técnicas entram com as histórias que as usam (US-28, US-31, US-34).

## Migration Plan

Mudança só aditiva, sem código anterior para migrar. Reverter é remover os diretórios criados pelo PR.
