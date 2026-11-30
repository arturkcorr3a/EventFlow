# Proposal

## Why

A US-09 ([cartão no Trello](https://trello.com/c/cuMqyQox)) pede que todo o ambiente suba com um único `docker compose up`, para desenvolver e demonstrar o sistema em qualquer máquina. Hoje cada serviço criado na US-11 sobe sozinho, apontando para um PostgreSQL iniciado à mão. Não há Kafka, Redis, Keycloak nem um meio de subir os serviços juntos. Sem isso, as histórias da R1 que usam mensageria e autenticação não têm onde rodar, e o *smoke test* da pipeline (estágio 6, US-10) não tem o que verificar.

Critérios de aceitação da história:

1. Sobem PostgreSQL, Redis, Kafka, uma UI de mensageria, Keycloak, todos os serviços e a SPA.
2. Todos os contêineres têm healthcheck e os serviços esperam suas dependências.
3. Tópicos do Kafka e realm do Keycloak são criados automaticamente na subida.

## What Changes

- `docker-compose.yml` na raiz com PostgreSQL (um banco e um usuário por serviço, mais o banco do Keycloak), Redis, Kafka em modo KRaft, Kafka UI, Mailpit (simulador de SMTP), Keycloak, os cinco serviços, o API Gateway e a SPA.
- Configurações de infraestrutura em `infra/`: script de criação dos bancos e usuários, script de criação dos tópicos conforme [`docs/estrutura-mensageria-kafka.md`](../../../../docs/estrutura-mensageria-kafka.md) (US-06) e arquivo do realm `eventflow` do Keycloak, com os papéis `CLIENTE`, `ORGANIZADOR`, `OPERADOR` e `ADMIN` e os clientes da SPA e do IAM.
- Healthcheck em todos os contêineres de longa duração e `depends_on` com `condition: service_healthy` (ou `service_completed_successfully` para os contêineres de inicialização). Cada serviço declara as dependências previstas na arquitetura C4, e não só as que o código usa hoje.
- Dockerfiles do modelo, dos cinco serviços e do gateway: `curl` instalado no estágio de runtime e instrução `HEALTHCHECK` sobre `/actuator/health`. Na SPA, `HEALTHCHECK` com o `wget` já presente na imagem do Nginx.
- `.env.example` na raiz com todas as variáveis do Compose e valores fictícios de desenvolvimento.
- Volume para os PDFs de ingressos montado no serviço de Emissão (decisão 2 da arquitetura C4).
- Script de verificação do ambiente, que confere saúde dos contêineres, tópicos, realm e isolamento dos bancos.
- README com o passo a passo para subir, verificar e derrubar o ambiente, e atualização dos documentos que registram o estado da implementação.

Fora do escopo: uso de Kafka, Redis e Keycloak no código dos serviços (produtores, consumidores, cache e validação de JWT ficam para US-13, US-14, US-31 e seguintes), usuários de exemplo no Keycloak, simulador do gateway financeiro (US-29/30), workflows do GitHub Actions (US-10) e configuração de produção.

## Capabilities

### New Capabilities

- `ambiente-local`: ambiente completo de desenvolvimento e demonstração orquestrado pelo Docker Compose: componentes que sobem, saúde e ordem de dependências, isolamento dos bancos, criação automática dos tópicos e do realm, configuração por arquivo de ambiente e persistência dos dados entre subidas.

### Modified Capabilities

Nenhuma. O endpoint de saúde dos serviços e do gateway (`servico-base` e `api-gateway`) não muda; a imagem só passa a consultá-lo pelo healthcheck. A origem da SPA no Compose entra na variável de CORS que o gateway já lê.

## Impact

- **Código novo:** `docker-compose.yml`, `.env.example`, `infra/postgres/`, `infra/kafka/`, `infra/keycloak/`, `scripts/` (verificação do ambiente).
- **Código alterado:** `Dockerfile` de `services/_template/`, dos cinco serviços e do gateway (`curl` e `HEALTHCHECK`), `Dockerfile` da Emissão (diretório dos PDFs) e `frontend/Dockerfile` (`HEALTHCHECK`).
- **Imagens externas:** PostgreSQL, Redis, Apache Kafka, Kafka UI (kafbat), Keycloak e Mailpit, com versões fixadas.
- **Documentos:** `README.md`, `infra/README.md`, `services/README.md` e READMEs dos serviços (subida pelo Compose), `docs/pipeline-desenvolvimento.md` (seção 6), `docs/arquitetura-c4.md` (seções 4.1 e 9), `docs/modelo-dados-conceitual.md` (seção 13) e `docs/estrutura-mensageria-kafka.md` (seção 9).
- **Outras histórias:** a US-10 passa a ter o ambiente para o *smoke test* (`docker compose up -d --wait`); US-12 a US-14 passam a ter o Keycloak com realm, papéis e clientes; as histórias de mensageria passam a ter os tópicos criados.
- **Pendência fora desta branch:** a cópia antiga de `estrutura-mensageria-kafka.md` na raiz de `main` deve ser removida na próxima integração de `develop` em `main`.
