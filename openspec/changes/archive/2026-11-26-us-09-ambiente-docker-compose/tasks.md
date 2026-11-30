# Tasks

Correspondência com o checklist `Tasks` do cartão: US-09.1 → grupos 1 e 2; US-09.2 → grupo 3; US-09.3 → grupo 4; US-09.4 → tarefa 2.3; US-09.5 → grupo 5; US-09.6 → grupos 1 a 6 (healthchecks e `depends_on` de cada componente) e tarefa 1.1 (`.env.example`); US-09.7 → tarefa 6.5.

## 1. Base do Compose e PostgreSQL

- [x] 1.1 Criar `.env.example` na raiz (senhas fictícias de cada banco, do Redis, do Keycloak e do segredo do cliente `eventflow-iam`) e `docker-compose.yml` com a rede, os volumes nomeados e o serviço `postgres` (`postgres:18.7-alpine`, healthcheck com `pg_isready`, porta 5432) usando `${VAR:?}` nos segredos (design D1, D3, D9); verificar com `docker compose config` sem erros e `docker compose up -d --wait postgres`
- [x] 1.2 Criar `infra/postgres/init-databases.sh` que cria `iam_db`, `inventario_db`, `checkout_db`, `emissao_db`, `telemetria_db` e `keycloak_db`, cada um com dono exclusivo e `REVOKE CONNECT ... FROM PUBLIC` (design D3); verificar após `docker compose down -v && docker compose up -d --wait postgres` que os seis bancos existem e que `psql -U iam -d inventario_db` é recusado
- [x] 1.3 Criar `scripts/check-environment.sh` com a estrutura de verificações (saída na primeira falha, opção `--full` para os cenários destrutivos) e as verificações do PostgreSQL: contêiner saudável e usuário `iam` sem acesso a `inventario_db` (design D12, item 6); verificar que o script passa com o PostgreSQL de pé e falha com ele parado
- [x] 1.4 Incluir no `--full` o cenário de variável obrigatória ausente (Compose sem `POSTGRES_PASSWORD` recusa a subida citando a variável); verificar executando o cenário
- [x] 1.5 Atualizar `docs/modelo-dados-conceitual.md` (seção 13: bancos por serviço e credenciais separadas implementados no Compose); verificar que o link para o `docker-compose.yml` funciona

## 2. Redis, Kafka e tópicos

- [x] 2.1 Adicionar `redis` (`redis:8.10-alpine`, `--requirepass`, AOF no volume `redis-data`, healthcheck `redis-cli ping`, porta 6379) (design D10); verificar com `docker compose up -d --wait redis` e `redis-cli` recusando comando sem senha
- [x] 2.2 Adicionar `kafka` (`apache/kafka:4.3.2`, KRaft com um nó broker e controlador, listeners `kafka:9092` e `localhost:9094`, `auto.create.topics.enable=false`, fator de replicação 1, volume `kafka-data`, healthcheck com `kafka-broker-api-versions.sh`) (design D4); verificar com `docker compose up -d --wait kafka` e um `kafka-topics.sh --list` pelo listener do host
- [x] 2.3 Criar `infra/kafka/create-topics.sh` com os dez tópicos (cinco de domínio e as DLTs) da seção 7 de `docs/estrutura-mensageria-kafka.md`, usando `--if-not-exists`, e o contêiner `kafka-init` dependente do `kafka` saudável (design D5); verificar que ele termina com código 0 na primeira subida e de novo com os tópicos já existentes
- [x] 2.4 Estender `scripts/check-environment.sh` com os itens 3 e 4 do design D12 (tópicos, partições e `retention.ms` esperados; publicação em tópico inexistente falha e não o cria); verificar que o script passa e que falha se um tópico for apagado à mão
- [x] 2.5 Atualizar a seção 9 de `docs/estrutura-mensageria-kafka.md` (criação automática dos tópicos implementada) e registrar em `infra/README.md` que mudanças de partições ou retenção pedem `docker compose down -v`; verificar que os valores do script e do documento coincidem

## 3. UI de mensageria e Mailpit

- [x] 3.1 Adicionar `kafka-ui` (`ghcr.io/kafbat/kafka-ui`, cluster apontando para `kafka:9092`, healthcheck no endpoint de saúde da aplicação, porta 8090) dependente do `kafka` saudável (design D2); verificar abrindo `http://localhost:8090` e vendo o cluster conectado com os tópicos
- [x] 3.2 Adicionar `mailpit` (`axllent/mailpit`, healthcheck `mailpit readyz`, portas 8025 e 1025); verificar enviando um e-mail de teste por SMTP e vendo-o na interface web
- [x] 3.3 Estender `scripts/check-environment.sh` com o item 8 do design D12 (e-mail enviado aparece na API do Mailpit) e a verificação de saúde da Kafka UI; verificar que o script passa
- [x] 3.4 Atualizar `docs/arquitetura-c4.md` (seção 4.1: UI de mensageria kafbat/kafka-ui e Mailpit como simulador de SMTP); verificar que a descrição coincide com o Compose

## 4. Keycloak e realm `eventflow`

- [x] 4.1 Criar `infra/keycloak/eventflow-realm.json` com os papéis `CLIENTE`, `ORGANIZADOR`, `OPERADOR` e `ADMIN`, `CLIENTE` entre os papéis padrão, o cliente público `eventflow-spa` (PKCE, origens `http://localhost:3000` e `http://localhost:5173`) e o cliente confidencial `eventflow-iam` (conta de serviço com `manage-users`, `view-users` e `query-users`, *direct access grants*, segredo por *placeholder* de variável de ambiente) (design D6); verificar que o JSON é válido e não contém segredo literal
- [x] 4.2 Adicionar `keycloak` (`start-dev --import-realm`, banco `keycloak_db`, usuário de bootstrap pelo `.env`, `KC_HOSTNAME=http://localhost:8180`, `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true`, `KC_HEALTH_ENABLED=true`, healthcheck por `/dev/tcp` em `/health/ready` na porta 9000, porta 8180) dependente do `postgres` saudável (design D6); verificar com `docker compose up -d --wait keycloak` e o console acessível em `http://localhost:8180`
- [x] 4.3 Estender `scripts/check-environment.sh` com o item 5 do design D12 (`openid-configuration` `200`, papéis e clientes presentes, token de `eventflow-iam` por credenciais do cliente) e, no `--full`, os cenários de papel padrão de um novo usuário e de realm preservado após `down`/`up`; verificar que o script passa
- [x] 4.4 Documentar em `infra/README.md` o realm, os clientes, os papéis, o endereço do emissor e o acesso ao console; verificar seguindo o texto para entrar no console

## 5. Imagens dos serviços e da SPA

- [x] 5.1 No `Dockerfile` de `services/_template/`, instalar `curl` no estágio de runtime e declarar `HEALTHCHECK` sobre `/actuator/health` na porta `${PORT:-__port__}` (design D7); verificar que `scripts/new-service.sh` gera um Dockerfile com a porta substituída (gerar num diretório temporário e apagar em seguida)
- [x] 5.2 Aplicar a mesma mudança aos Dockerfiles de `iam`, `inventario`, `checkout`, `emissao`, `telemetria` e `gateway`; verificar com `docker build` de cada um e `docker inspect` mostrando o healthcheck, e com `diff` contra o modelo mostrando só nome e porta
- [x] 5.3 No `Dockerfile` da Emissão, criar `/data/ingressos` com dono `eventflow`, com comentário explicando por que a linha não está no modelo (design D11); verificar que o processo grava no volume montado
- [x] 5.4 No `frontend/Dockerfile`, declarar `HEALTHCHECK` com `wget -q --spider http://localhost/`; verificar com `docker build` e `docker inspect`
- [x] 5.5 Atualizar `services/README.md` (healthcheck da imagem e `curl` no runtime como parte do modelo) e `frontend/README.md`; verificar que a descrição coincide com os Dockerfiles

## 6. Serviços, gateway e SPA no Compose

- [x] 6.1 Adicionar os cinco serviços com `build`, variáveis de banco, as variáveis reservadas do design D9 e o `depends_on` da tabela do design D8, portas 8081 a 8085, e o volume `ingressos-pdf` na Emissão; verificar com `docker compose config` que as dependências coincidem com a tabela D8 e com os cinco serviços `healthy`
- [x] 6.2 Adicionar o `gateway` (URLs internas dos serviços, `CORS_ALLOWED_ORIGINS` com `http://localhost:3000` e `http://localhost:5173`, porta 8080, dependente dos cinco serviços e do Keycloak) e a `spa` (`build.args` `VITE_API_URL=http://localhost:8080`, porta 3000, dependente do gateway); verificar com `docker compose up -d --wait` completo
- [x] 6.3 Estender `scripts/check-environment.sh` com os itens 1, 2 e 7 do design D12 (todos os contêineres saudáveis ou concluídos, `/actuator/health` `UP` em cada serviço e no gateway, preflight CORS da origem da SPA e `/meus-ingressos` `200`) e, no `--full`, os cenários de serviço `unhealthy` com o PostgreSQL parado, de persistência após `down`/`up` e de ambiente zerado após `down -v`; verificar que o script passa
- [x] 6.4 Atualizar o README de cada serviço (executar pelo Compose ou só a infraestrutura pelo Compose com o serviço no host; variáveis reservadas e a história de cada uma) e substituir o `docker run` avulso do PostgreSQL; verificar seguindo o texto num dos serviços
- [x] 6.5 Escrever no `README.md` da raiz o passo a passo para subir (`cp .env.example .env`, `docker compose up -d --wait`), verificar (`scripts/check-environment.sh`), acessar cada componente (tabela de portas do design D9), subir só a infraestrutura e derrubar com e sem `-v`, além de requisitos (Docker, memória) e o tempo da primeira subida; verificar seguindo o texto a partir de um clone limpo
- [x] 6.6 Atualizar `docs/pipeline-desenvolvimento.md` (seção 6: `docker-compose.yml` implementado e `scripts/check-environment.sh` disponível para o *smoke test*) e `docs/arquitetura-c4.md` (seção 4.1: volume `ingressos-pdf`; seção 9: orquestração implementada); verificar os links

## 7. Verificação integrada

- [x] 7.1 A partir de um clone limpo (`docker compose down -v`, sem imagens do projeto), executar `cp .env.example .env`, `docker compose up -d --wait` e `scripts/check-environment.sh --full`; verificar que tudo passa e registrar no PR o tempo da primeira subida e a memória usada
- [x] 7.2 Executar `openspec validate us-09-ambiente-docker-compose --strict` e conferir os critérios de aceitação do cartão contra os cenários da spec; verificar que a validação passa e que cada critério tem cenário correspondente

## Workflow follow-up

- Arquivar a mudança na branch da história, antes de pedir a revisão, para que o PR leve código, specs consolidadas e a mudança arquivada juntos.
- Abrir o PR para `develop` com o título `chore: US-09 criar ambiente completo com Docker Compose`, citando também a US-06 (documento de mensageria) e a pendência da cópia antiga de `estrutura-mensageria-kafka.md` na raiz de `main`.
- No Trello: marcar o checklist da US-09, trocar a etiqueta para **Em revisão** e registrar o link do PR; registrar o mesmo link no cartão da US-06.
