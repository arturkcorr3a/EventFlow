# Tasks

Os grupos 1 a 5 correspondem aos itens do checklist `Tasks` do cartão no Trello (US-18.1 a US-18.5), indicados entre parênteses; o grupo 0 é a preparação e o grupo 6 fecha a documentação e a verificação. As decisões citadas (D1 a D10) estão em `design.md`. Todos os comandos `./mvnw` rodam em `services/inventario/`.

## 0. Preparação

- [ ] 0.1 Combinar com o Artur o formato do conversor de papéis do JWT (D4): se já existe na branch da US-13, reaproveitar; senão, seguir o desenho de D4 e avisá-lo. Registrar o combinado num comentário do cartão da US-18
- [ ] 0.2 Abrir a página `2 · Organizador` do Figma e anotar a tela `O-nn` da US-18 (D10); se a cota do MCP estiver esgotada, registrar a divergência no PR
- [x] 0.3 Adicionar ao `services/inventario/pom.xml` os starters `spring-boot-starter-security-oauth2-resource-server` e `spring-kafka`, e nos testes `spring-boot-starter-security-oauth2-resource-server-test`, `testcontainers-kafka` e `spring-kafka-test` se necessário. Verificar com `./mvnw -B compile` e `./mvnw -B spotless:check checkstyle:check`

## 1. Entidade Evento com máquina de estados (US-18.1)

- [x] 1.1 Criar em `domain` `EstadoEvento`, `Evento`, `SetorResumo` e as exceções `EventoInvalidoException`, `TransicaoInvalidaException` e `PublicacaoNegadaException` (D1). Verificar com `./mvnw test` e `ArchitectureTest` verde
- [x] 1.2 Escrever os testes unitários de `Evento`: validação dos campos e de `aberturaVendasEm` ≤ `dataHora`; todas as transições válidas e todas as inválidas (matriz 4×4 de estados); edição só em `RASCUNHO`; publicação com todas as combinações de pendência (sem imagem, data passada, sem setor, sem lote) listadas juntas, com o relógio injetado. Verificar com `./mvnw test` e cobertura de `domain` ≥ 70% no JaCoCo (`./mvnw test jacoco:report`)
- [x] 1.3 Criar `V2__evento.sql` (D3) e o IT `EventoPersistenceIT` com Testcontainers: tabela e `CHECK` de estado existem, estado fora dos quatro valores é recusado, `organizador_usuario_id` é obrigatório. Verificar com `./mvnw verify -Dit.test=EventoPersistenceIT`
- [x] 1.4 Implementar a porta `EventoRepository` em `application` e `persistence/JdbcEventoRepository` (inserir, buscar por id e dono, atualizar campos, mudar estado com `UPDATE ... WHERE estado = ?`, listar por dono e listar publicados, ambos paginados). Cobrir no IT: duas mudanças de estado concorrentes sobre o mesmo evento, só uma vence; paginação com 25 eventos e `size=10`; ordem de cada listagem. Verificar com `./mvnw verify`

## 2. API do Organizador restrita ao dono (US-18.2)

- [x] 2.1 Criar `config/SecurityConfig` com o conversor de papéis (D4), as regras por prefixo e as variáveis `KEYCLOAK_ISSUER_URI` e `KEYCLOAK_JWK_SET_URI` em `RequiredEnvironmentVariables` e `.env.example`. Atualizar `RequiredEnvironmentVariablesTest` e `BaseServiceIT` para as novas variáveis, e conferir que os cenários de `servico-base` (health público) continuam passando. Verificar com `./mvnw verify`
- [x] 2.2 Implementar `application/EventoService` (criar, alterar, consultar, listar, cancelar, encerrar) com teste unitário (Mockito) de cada caso e da recusa por dono diferente (mesma exceção do evento inexistente, D9). Verificar com `./mvnw test`
- [x] 2.3 Implementar `api/OrganizadorEventoController`, os DTOs com validação (`400` com `campos`), o tratamento de exceções em `api/ErroApi` (`400`, `404`, `409`, `422`, corpo de D9) e o `CatalogoController` público. Verificar com testes `@WebMvcTest` com `jwt()` cobrindo `201`, `400`, `404`, `409`, e que `organizadorUsuarioId` vem do token e não do corpo
- [x] 2.4 Criar o IT `EventoApiIT` (servidor JWKS de teste, como no `PerfilIT` do IAM) com os cenários de `eventos`: cadastro, `400` por campo, estados e transições inválidas, edição só em rascunho, propriedade entre dois Organizadores, paginação, `401` sem token, expirado, outra chave e outro emissor, `403` para `CLIENTE`, `ADMIN` e `OPERADOR`. Verificar com `./mvnw verify -Dit.test=EventoApiIT`
- [x] 2.5 Cobrir no mesmo IT o catálogo público: só `PUBLICADO` aparece, sem token, e `organizadorUsuarioId` ausente na resposta. Usar a implementação de teste da porta `ComposicaoEvento` para publicar. Verificar com o mesmo comando

## 3. Upload de imagem (US-18.3)

- [x] 3.1 Criar a porta `ArmazenamentoImagem` e `persistence/ArmazenamentoImagemLocal` (D6): detecção por *magic bytes*, limite de 2 MiB, nome gerado, gravação em temporário com `ATOMIC_MOVE`, remoção da imagem anterior. Testes unitários e de arquivo temporário (`@TempDir`): PNG, JPEG e WebP aceitos; texto chamado `foto.png` recusado; nome com `../` ignorado, sem nada gravado fora do diretório; substituição apaga a anterior. Verificar com `./mvnw test`
- [x] 3.2 Implementar `PUT /api/inventario/organizador/eventos/{id}/imagem` e `GET /api/inventario/imagens/{nome}` (padrão estrito de nome, `Cache-Control` e `X-Content-Type-Options: nosniff`), a variável `IMAGENS_DIR` e `spring.servlet.multipart.*`. Verificar com testes `@WebMvcTest` de `200`, `415`, `413`, `409` (evento publicado), `404` (outro dono) e `404` para `..%2F`
- [x] 3.3 Acrescentar ao `EventoApiIT` o ciclo de imagem de ponta a ponta com diretório temporário: enviar, ler sem token com o `Content-Type` certo, substituir, e se a atualização do banco falha o arquivo novo é removido. Verificar com `./mvnw verify`
- [x] 3.4 Adicionar ao `docker-compose.yml` o volume `evento-imagens` montado em `/data/imagens` e `IMAGENS_DIR` no serviço `inventario`, e `IMAGENS_DIR` ao `services/inventario/.env.example`. Verificar com `docker compose config`, e subindo o Inventário: enviar uma imagem, `docker compose down`, subir de novo e a imagem ainda responde `200`

## 4. Publicação e event.published (US-18.4)

- [x] 4.1 Criar `V3__outbox.sql` (D7) e a porta `ComposicaoEvento` com `ComposicaoVazia` como bean padrão, ambas em `application`/`persistence`. Verificar com IT de que a tabela, o índice parcial e a unicidade de `sequencia` existem
- [x] 4.2 Implementar `application/PublicarEventoService` e `persistence/JdbcOutboxRepository`: o `UPDATE` condicional do estado, a leitura da composição e o `INSERT` na `outbox` numa só transação, com o payload da seção 5.1 do documento de mensageria. Testes unitários do payload e da recusa `422` (nada gravado). Verificar com `./mvnw test`
- [x] 4.3 Cobrir em IT os cenários de `outbox-inventario` sobre a transação: publicar grava evento e linha juntos; falha na gravação da linha (forçada) deixa o evento em `RASCUNHO`; cancelar e encerrar não gravam linha; duas chamadas de publicar simultâneas gravam uma linha. Verificar com `./mvnw verify`
- [x] 4.4 Implementar em `messaging` o `EnvelopeKafka` (envelope da seção 4, serialização JSON, `eventId` = `outbox.id`) com teste unitário do contrato, e `workers/OutboxRelay` com `FOR UPDATE SKIP LOCKED`, lote de 50, `acks=all` e produtor idempotente (D7). Variável `KAFKA_BOOTSTRAP_SERVERS` obrigatória e intervalo configurável. Verificar com `./mvnw -B spotless:check checkstyle:check test`
- [x] 4.5 Criar o IT `OutboxRelayIT` com Kafka e PostgreSQL em Testcontainers: mensagem chega a `inventario.eventos` com o envelope e a chave `eventoId` e `publicado_em` é preenchido; três linhas saem em ordem de `sequencia`; com o broker parado, a API responde `200`, a linha fica pendente e o worker volta a publicar quando o broker volta; duas instâncias do worker sobre dez linhas publicam cada uma uma vez. Verificar com `./mvnw verify -Dit.test=OutboxRelayIT`
- [x] 4.6 Teste de ponta a ponta no IT: publicar um evento pela API (com a composição de teste de dois setores) e ler o `event.published` no tópico com `setores[]` preenchido. Verificar com `./mvnw verify`

## 5. Telas do Organizador (US-18.5)

- [x] 5.1 Criar `src/api/eventos.ts` com as chamadas (listar, criar, alterar, publicar, encerrar, cancelar, enviar imagem) sobre o cliente `api`, com tipos e o tratamento do corpo de erro (D9). Verificar com `npm run build` e testes Vitest com `fetch` falso
- [x] 5.2 Criar `pages/organizador/EventosPage.tsx` (lista paginada, vazio, `403`, falha) e registrar as rotas de `spa-organizador-eventos` em `app/routes.tsx` e em `routes.test.tsx`, preservando `/organizador`. Verificar com testes Vitest dos quatro cenários de lista e do convite sem sessão
- [x] 5.3 Criar `pages/organizador/EventoFormPage.tsx` (criação, edição de rascunho, somente leitura nos demais estados, imagem, erros `400` junto dos campos). Verificar com testes Vitest de criar, erro de validação com valores mantidos e somente leitura
- [x] 5.4 Acrescentar os botões Publicar, Encerrar e Cancelar evento (com confirmação), a lista das pendências do `422` e a atualização do estado só após sucesso. Adicionar ao `Layout.tsx` o link "Meus eventos" para quem tem sessão. Verificar com `npm run lint && npm test && npm run build`

## 6. Documentação e verificação ponta a ponta

- [x] 6.1 Atualizar `services/inventario/README.md` (rotas, variáveis novas, volume de imagens, a limitação de D5, como obter um token de Organizador no Keycloak local) e `frontend/README.md`. Verificar seguindo o roteiro escrito
- [x] 6.2 Atualizar `docs/arquitetura-c4.md` §5.2 (Controlador de Catálogo e Eventos, caso de uso, volume de imagens e a tabela de componentes com US-18) e `docs/estrutura-mensageria-kafka.md` §8 (o produtor de `event.published` passa a existir). Verificar que os links e as menções às histórias continuam corretos
- [ ] 6.3 Roteiro manual com o ambiente completo (`docker compose up -d --wait`): criar um usuário, dar o papel `ORGANIZADOR` pelo console do Keycloak, cadastrar um evento e subir a imagem pela SPA, tentar publicar e ver o `422`; com uma implementação de teste da composição (perfil de teste ou SQL manual nas tabelas das US-19/20 se já existirem), publicar e ver a mensagem em `inventario.eventos` no Kafka UI (`http://localhost:8090`). Registrar o resultado na descrição do PR
- [ ] 6.4 Rodar `openspec validate us-18-cadastrar-publicar-evento --strict`, as verificações completas do Inventário (`./mvnw -B spotless:check checkstyle:check verify`) e da SPA (`npm run lint && npm test && npm run build`), e `scripts/check-environment.sh` com o ambiente no ar, todas passando

## Desvios do plano durante a implementação

- `PublicarEventoService` e `EventoService` viraram uma só classe (`EventoService`), porque publicar compartilha a busca por dono e a transação com as demais operações; a transação de publicação segue sendo uma só (D7).
- Os testes de persistência (itens 1.3, 1.4, 4.1 e 4.3) foram cobertos dentro de `EventoApiIT` (corrida de duas publicações, paginação, `CHECK` de estado pela API, queda na gravação da `outbox` simulada renomeando a tabela) e de `OutboxRelayIT` (`SKIP LOCKED`, queda do broker, reentrega), em vez de um `EventoPersistenceIT` à parte.
- O teste `BaseServiceIT` passou a esperar as migrações 1 a 3, e a migração quebrada do teste foi renomeada para `V99__broken.sql` para não colidir com a `V2__evento.sql`.
- Evento com `..%2F` no nome da imagem: a borda HTTP (Spring Security) recusa antes do serviço; a spec passou a aceitar `400` ou `404`, nunca `200`.
- Verificado no Compose real (Keycloak, Kafka, PostgreSQL): usuário com papel `ORGANIZADOR`, `401` sem token, criação, upload multipart, imagem pública e `422` na publicação; a imagem continua servida depois de recriar o contêiner. O roteiro pela SPA (6.3) e `scripts/check-environment.sh` com o ambiente completo (6.4) não foram rodados.
- Pendentes: 0.1 (combinar com o Artur), 0.2 (tela do Figma), 6.3 e 6.4.

## Workflow follow-up

- Antes de implementar, pedir revisão da proposta (esta mudança) em um PR só com os artefatos, como prevê o processo de desenvolvimento (revisão de spec).
- Comentar nos cartões das US-19 e US-20 que a implementação de `ComposicaoEvento` é delas (D5).
- Arquivar a mudança com `/opsx:archive` na própria branch, como último commit antes de pedir revisão do código (specs consolidadas em `openspec/specs/` e mudança em `changes/archive/`).
- Abrir o PR para `develop` com o template do repositório e o título `feat: US-18 ...`; registrar a branch e os PRs no cartão do Trello, marcar os itens US-18.1 a US-18.5 do checklist e trocar a etiqueta para `Em revisão`.
