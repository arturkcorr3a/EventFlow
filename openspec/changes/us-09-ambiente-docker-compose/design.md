# Design

## Context

A motivação e o escopo estão em `proposal.md`, e os requisitos em `specs/ambiente-local/spec.md`. A US-11 deixou prontos:

- os seis projetos Spring Boot (cinco serviços e gateway), cada um com Dockerfile multi-stage, `/actuator/health` como único endpoint exposto do Actuator e configuração por variáveis de ambiente. Os serviços recusam a subida sem `DB_URL`, `DB_USER` e `DB_PASSWORD`, e o gateway lê `*_URL` e `CORS_ALLOWED_ORIGINS`;
- a SPA com Dockerfile (build com Node e runtime com Nginx), em que `VITE_API_URL` entra no bundle durante o build.

A imagem de runtime dos serviços (`eclipse-temurin:21-jre`) não tem `curl` nem `wget`, e o processo roda com o usuário `eventflow` (uid 10001). Os testes de integração já usam `postgres:18-alpine`.

Restrições vindas dos documentos:

- `arquitetura-c4.md`: dependências de cada contêiner (seção 4), Keycloak como provedor OIDC com papéis `CLIENTE`, `ORGANIZADOR`, `OPERADOR` e `ADMIN`, volume dos PDFs montado na Emissão (seção 8, decisão 2).
- `estrutura-mensageria-kafka.md`: tópicos, partições e retenção (seções 3.1 e 7), além de `auto.create.topics.enable=false`.
- `modelo-dados-conceitual.md`: um banco e credenciais exclusivas por serviço.
- `pipeline-desenvolvimento.md`: o *smoke test* da US-10 roda `docker compose up -d --wait` e consulta `/actuator/health`.

Decisões tomadas com o grupo antes da proposta: o healthcheck dos serviços usa `curl` instalado no runtime, e o `depends_on` declara as dependências previstas na arquitetura, não só as que o código usa hoje.

## Goals / Non-Goals

**Goals:**

- Um `docker compose up -d --wait` sobe tudo e só termina com sucesso quando tudo está saudável. Esse é o mesmo comando do *smoke test* da US-10.
- Rodar na infraestrutura do Compose um serviço iniciado fora dele (pela IDE ou com `./mvnw spring-boot:run`), com Kafka, Redis, PostgreSQL e Keycloak acessíveis pelo host.
- Deixar Keycloak, tópicos e Redis prontos para as histórias da R1, sem mudar o código dos serviços.

**Non-Goals:**

- Configuração de produção: réplicas, TLS, múltiplos brokers, limites de recurso, segredos em cofre.
- Usuários de exemplo no Keycloak. Um usuário criado só no Keycloak ficaria sem a linha correspondente em `USUARIO` (`iam_db`); o cadastro e a sincronização são das histórias US-12 a US-16.
- Clientes Kafka, Redis e OIDC no código dos serviços. As variáveis de conexão já são passadas aos contêineres, mas só serão lidas pelas histórias que usarem esses componentes.
- Simulador do gateway financeiro (US-29/30).
- Recarga automática do código (*hot reload*) dentro dos contêineres.

## Decisions

### D1. Um único arquivo Compose na raiz, configurações em `infra/`

`docker-compose.yml` fica na raiz, onde a pipeline e o enunciado o esperam. Scripts e arquivos montados nos contêineres ficam em `infra/<componente>/`: `infra/postgres/`, `infra/kafka/` e `infra/keycloak/`. Os serviços e a SPA são construídos a partir dos seus diretórios (`build: services/<nome>`), sem imagem publicada.

Alternativas consideradas:

- **Vários arquivos (`compose.infra.yml` + `compose.apps.yml`):** separaria a infraestrutura dos serviços, mas o critério pede um único comando, e o mesmo efeito se obtém subindo só alguns serviços (`docker compose up -d postgres redis kafka-init keycloak`).
- **Perfis do Compose:** úteis para componentes opcionais, mas aqui tudo é obrigatório na subida padrão.

### D2. Versões das imagens externas

As tags são fixadas, para que a subida seja reproduzível. Em cada linha foi escolhida a versão mais recente que já tinha correções publicadas, evitando lançamentos `.0` de poucos dias.

| Componente | Imagem | Tag |
|---|---|---|
| PostgreSQL | `postgres` | `18.7-alpine` (mesma linha 18 dos testes de integração) |
| Redis | `redis` | `8.10-alpine` |
| Kafka | `apache/kafka` | `4.3.2` (imagem oficial, KRaft) |
| UI de mensageria | `ghcr.io/kafbat/kafka-ui` | `v1.5.0` |
| Keycloak | `quay.io/keycloak/keycloak` | `26.8.2` |
| SMTP | `axllent/mailpit` | `v1.33` |

A UI de mensageria escolhida é a kafbat/kafka-ui, continuação mantida da Provectus Kafka-UI citada na arquitetura C4, que não recebe atualizações desde 2023. A Redpanda Console foi descartada porque parte das funções depende de licença.

### D3. PostgreSQL: uma instância, um banco e um usuário por serviço

Um único contêiner PostgreSQL com um script em `/docker-entrypoint-initdb.d/` (`infra/postgres/init-databases.sh`). Na primeira subida, ele cria `iam_db`, `inventario_db`, `checkout_db`, `emissao_db`, `telemetria_db` e `keycloak_db`, cada um com dono exclusivo e senha lida do ambiente, e executa `REVOKE CONNECT ... FROM PUBLIC` em cada banco, para que um usuário não entre no banco de outro.

Alternativas consideradas:

- **Um contêiner PostgreSQL por serviço:** isolamento mais forte, mas seis instâncias pesam na máquina do desenvolvedor e na pipeline. A arquitetura C4 já fala em "cinco bancos de dados lógicos isolados" com credenciais restritas, o que uma instância atende.
- **Keycloak com H2 embutido (`dev-file`):** dispensaria o `keycloak_db`, mas os usuários cadastrados no Keycloak não sobreviveriam à recriação do contêiner, enquanto o `iam_db` continuaria com eles. Por isso os dois ficam no mesmo volume.

Os scripts de `docker-entrypoint-initdb.d` só rodam com o volume vazio. Mudar bancos ou senhas exige `docker compose down -v`, o que fica registrado no README.

### D4. Kafka em KRaft com dois listeners

Um nó com os papéis de broker e de controlador (`process.roles=broker,controller`). Ele tem dois listeners: `kafka:9092`, para os contêineres da rede do Compose, e `localhost:9094`, para serviços rodando no host. `auto.create.topics.enable=false`, fator de replicação 1 e `min.insync.replicas=1`, como no documento de mensageria (seção 3.4). O healthcheck usa `kafka-broker-api-versions.sh` contra o listener interno.

### D5. Tópicos criados por um contêiner de inicialização

O contêiner `kafka-init` usa a mesma imagem do Kafka, depende do broker saudável e executa `infra/kafka/create-topics.sh`. O script cria cada tópico e sua DLT com `kafka-topics.sh --create --if-not-exists --partitions N --config retention.ms=...`. A lista de tópicos fica no próprio script, numa tabela que espelha a seção 7 de `estrutura-mensageria-kafka.md`, e um comentário aponta para o documento. Os quatro serviços que usam Kafka dependem de `kafka-init` com `condition: service_completed_successfully`.

Alternativas consideradas:

- **Criação pelos próprios serviços (`NewTopic` do Spring Kafka):** espalharia o contrato pelos cinco serviços, e o tópico nasceria com a configuração do primeiro serviço que subisse.
- **`auto.create.topics.enable=true`:** criaria tópicos com a configuração padrão do broker, e um erro de digitação geraria um tópico novo em silêncio.

O `--if-not-exists` não altera partições nem retenção de um tópico existente. Mudanças de contrato pedem `docker compose down -v` em desenvolvimento, ou um passo de migração quando houver dados a preservar.

### D6. Keycloak com importação do realm

O Keycloak roda com `start-dev --import-realm`, banco `keycloak_db` e o arquivo `infra/keycloak/eventflow-realm.json` montado em `/opt/keycloak/data/import/`. O realm `eventflow` contém:

- os papéis de realm `CLIENTE`, `ORGANIZADOR`, `OPERADOR` e `ADMIN`, com `CLIENTE` entre os papéis padrão (`default-roles-eventflow`);
- o cliente `eventflow-spa`: público, fluxo de código com PKCE, *redirect URIs* e *web origins* da SPA no Compose e no Vite;
- o cliente `eventflow-iam`: confidencial, com conta de serviço que tem os papéis `manage-users`, `view-users` e `query-users` de `realm-management`, e *direct access grants* habilitado, porque o IAM coordena o login (arquitetura C4, seção 5.1). O segredo vem da variável `KEYCLOAK_IAM_CLIENT_SECRET`, por meio do *placeholder* de variável de ambiente que o Keycloak resolve na importação.

Se o realm já existir, a importação é ignorada (comportamento padrão do `--import-realm`), o que preserva os usuários cadastrados.

**Emissor dos tokens.** O navegador acessa o Keycloak por `http://localhost:8180`, e os contêineres por `http://keycloak:8080`. Para que o `iss` dos tokens seja o mesmo nos dois caminhos, o Keycloak recebe `KC_HOSTNAME=http://localhost:8180` e `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true`. Os serviços recebem desde já `KEYCLOAK_ISSUER_URI` (endereço do host) e `KEYCLOAK_JWK_SET_URI` (endereço interno), que as histórias de JWT (US-13/14) vão ler.

**Healthcheck.** A imagem do Keycloak não tem `curl`. O healthcheck usa o `bash` da imagem para fazer `GET /health/ready` na porta de gestão 9000 (`KC_HEALTH_ENABLED=true`) por `/dev/tcp` e procura `"UP"` na resposta.

### D7. Healthcheck dos serviços: `curl` no runtime e `HEALTHCHECK` na imagem

No Dockerfile do modelo, dos cinco serviços e do gateway, o estágio de runtime instala `curl` (`apt-get install --no-install-recommends curl` e limpeza das listas do apt) e declara:

```dockerfile
HEALTHCHECK --interval=10s --timeout=3s --start-period=60s --retries=5 \
  CMD curl -fsS "http://localhost:${PORT:-<porta>}/actuator/health" || exit 1
```

Como o healthcheck fica na imagem, ele vale no Compose, num `docker run` isolado e no *smoke test*. A SPA declara um `HEALTHCHECK` com `wget -q --spider http://localhost/`, já disponível na imagem `nginx:alpine`.

Alternativas consideradas (decidido com o grupo):

- **Healthcheck em Java sem dependência externa** (uma classe ou o `jshell` chamando o endpoint): evita o pacote extra, mas acrescenta código a manter em seis projetos ou sobe uma JVM a cada verificação.
- **Imagem com shell mínimo e `wget` (Alpine/BusyBox):** mudaria a imagem base dos serviços, uma decisão maior que esta história.

A mudança no Dockerfile é comum a todos os serviços e entra no modelo e nos cinco serviços no mesmo PR, como pede `services/README.md`.

### D8. Dependências declaradas conforme a arquitetura

| Contêiner | Depende de (condição) |
|---|---|
| `postgres`, `redis`, `kafka`, `mailpit` | — |
| `kafka-init` | `kafka` (saudável) |
| `kafka-ui` | `kafka` (saudável) |
| `keycloak` | `postgres` (saudável) |
| `iam` | `postgres`, `redis`, `keycloak` (saudáveis) |
| `inventario` | `postgres`, `redis`, `keycloak` (saudáveis); `kafka-init` (concluído) |
| `checkout` | `postgres`, `keycloak` (saudáveis); `kafka-init` (concluído) |
| `emissao` | `postgres`, `keycloak`, `mailpit` (saudáveis); `kafka-init` (concluído) |
| `telemetria` | `postgres`, `keycloak` (saudáveis); `kafka-init` (concluído) |
| `gateway` | os cinco serviços e `keycloak` (saudáveis) |
| `spa` | `gateway` (saudável) |

Todo serviço de domínio depende do Keycloak porque valida o JWT localmente com as chaves JWKS (arquitetura C4, seção 8, decisão 4). Os serviços que usam Kafka dependem de `kafka-init`, e por meio dele do broker.

As chamadas entre serviços (Checkout → Inventário) não entram no `depends_on`. Elas acontecem em tempo de execução, e cada serviço precisa tolerar a ausência do outro, com *timeout* e resposta de erro. Uma dependência de subida esconderia essa falha no ambiente local.

### D9. Variáveis de ambiente e portas

Um `.env.example` na raiz com todas as variáveis, com valores fictícios. O Compose usa `${VAR:?mensagem}` nas senhas e segredos, então a subida falha citando a variável quando ela falta. Valores que não são segredo (portas, versões) ficam com padrão no próprio Compose (`${VAR:-padrão}`). O README pede `cp .env.example .env` antes do primeiro `docker compose up`.

Portas publicadas no host:

| Componente | Porta no host |
|---|---|
| SPA (Nginx) | 3000 |
| API Gateway | 8080 |
| Serviços (iam a telemetria) | 8081 a 8085 |
| Keycloak (console e OIDC) | 8180 |
| Kafka UI | 8090 |
| Mailpit (web / SMTP) | 8025 / 1025 |
| PostgreSQL | 5432 |
| Redis | 6379 |
| Kafka (listener do host) | 9094 |

A SPA usa a porta 3000, e não a 5173, para não disputar a porta com o servidor de desenvolvimento do Vite. `CORS_ALLOWED_ORIGINS` do gateway recebe as duas origens. `VITE_API_URL` é passado como `build.args` com `http://localhost:8080`, pois quem chama o gateway é o navegador, pelo host.

Variáveis passadas aos serviços, além das do banco: `KAFKA_BOOTSTRAP_SERVERS=kafka:9092`, `REDIS_HOST`, `REDIS_PORT` e `REDIS_PASSWORD` (IAM e Inventário), `KEYCLOAK_ISSUER_URI` e `KEYCLOAK_JWK_SET_URI` (todos, inclusive o gateway), `KEYCLOAK_URL`, `KEYCLOAK_CLIENT_ID` e `KEYCLOAK_CLIENT_SECRET` (IAM, para o adaptador do Keycloak), `INVENTARIO_URL` (Checkout, para a consulta da reserva), `SMTP_HOST` e `SMTP_PORT` (Emissão) e `PDF_STORAGE_DIR` (Emissão). Os nomes ficam registrados no README de cada serviço como "reservada para a US-xx", sem se tornarem obrigatórios em `RequiredEnvironmentVariables`.

### D10. Redis com senha

O Redis sobe com `--requirepass ${REDIS_PASSWORD}` e persistência AOF no volume `redis-data`. O healthcheck é `redis-cli -a "$REDIS_PASSWORD" ping`. Mesmo em desenvolvimento, a senha evita que o hábito de um Redis aberto chegue à configuração de outros ambientes.

### D11. Volume dos PDFs na Emissão

O volume nomeado `ingressos-pdf` é montado em `/data/ingressos` no contêiner da Emissão, e `PDF_STORAGE_DIR=/data/ingressos`. O Dockerfile da Emissão cria esse diretório com dono `eventflow`. Um volume nomeado novo herda o dono do diretório da imagem, então o processo sem privilégios consegue gravar. Essa linha existe só no Dockerfile da Emissão e não vai para o modelo; a diferença fica registrada num comentário.

### D12. Verificação do ambiente por script

`scripts/check-environment.sh` verifica o ambiente de pé e sai com código diferente de zero na primeira falha. Ele é o teste automatizado dos cenários de `ambiente-local` e poderá ser chamado pelo *smoke test* da US-10. As verificações são:

1. todos os contêineres de longa duração `healthy` e os de inicialização com saída 0 (`docker compose ps --format json`);
2. `/actuator/health` de cada serviço e do gateway respondendo `UP`;
3. tópicos e DLTs existentes, com as partições e a retenção esperadas (`kafka-topics.sh --describe` e `kafka-configs.sh --describe` dentro do contêiner do Kafka);
4. publicação num tópico inexistente falhando sem criá-lo;
5. `openid-configuration` do realm respondendo `200`, papéis e clientes presentes (Admin API com o usuário de bootstrap) e token emitido para `eventflow-iam` pelo fluxo de credenciais do cliente;
6. usuário `iam` sem conseguir conectar em `inventario_db` (`psql` dentro do contêiner do PostgreSQL);
7. preflight CORS da origem `http://localhost:3000` aceito pelo gateway e `/meus-ingressos` respondendo `200` na SPA;
8. e-mail de teste enviado ao Mailpit e visível na sua API.

Os cenários que derrubam componentes ou recriam volumes (banco inacessível deixa o serviço `unhealthy`, persistência entre subidas, ambiente zerado com `down -v`, variável obrigatória ausente) são destrutivos. Eles ficam numa opção `--full` do mesmo script, que não roda por padrão.

Alternativa considerada: **testes com Testcontainers `ComposeContainer` num projeto Java.** Seria o mesmo estilo dos testes de integração, mas acrescentaria um projeto Maven só para isso, e o *smoke test* da pipeline já é definido como comandos do Compose.

## Risks / Trade-offs

- [`docker compose up --wait` pode tratar como falha um contêiner que terminou, mesmo com código 0, conforme a versão do Compose] → Verificado na implementação com o Compose v5.7: o `kafka-init` concluído com código 0 não faz o `--wait` falhar.
- [Primeira subida lenta: build de seis imagens Maven, uma de Node e download das imagens externas] → O cache do Maven por `--mount=type=cache` nos Dockerfiles já reduz as subidas seguintes. O README avisa sobre o tempo da primeira vez. O `start_period` dos healthchecks cobre a inicialização da JVM e do Keycloak.
- [Uso de memória com cerca de 15 contêineres, incluindo seis JVMs e o Keycloak] → O README indica a memória mínima recomendada para o Docker e como subir só a infraestrutura, rodando o serviço em desenvolvimento pelo host.
- [Script de tópicos e documento de mensageria podem divergir] → O script referencia a seção 7 do documento, e o `check-environment.sh` compara partições e retenção com os valores esperados. Mudar um dos dois exige mudar o outro no mesmo PR (seção 10 do processo de GCS).
- [`--if-not-exists` não aplica mudanças em tópicos já criados] → Registrado no README: mudanças de partições ou retenção pedem `docker compose down -v` em desenvolvimento.
- [Volume do PostgreSQL criado antes de uma mudança no script de bancos] → O script só roda com o volume vazio; o README orienta `docker compose down -v`.
- [Emissor (`iss`) diferente entre navegador e contêineres] → `KC_HOSTNAME` fixo com *backchannel* dinâmico (D6). Fica para a US-13 validar com um token real.
- [`curl` aumenta a imagem de runtime em poucos MB e acrescenta um pacote a manter atualizado] → Aceito pelo grupo (D7).
- [Variáveis passadas aos serviços ainda não lidas pelo código] → Documentadas como reservadas; as histórias que as usarem decidem se viram obrigatórias.

## Migration Plan

Não há ambiente anterior a migrar. Quem roda um serviço pelo `docker run` do README de cada serviço passa a usar o Compose: `cp .env.example .env` e `docker compose up -d --wait`. Para voltar atrás, basta reverter o PR; os projetos continuam subindo sozinhos como na US-11.
