# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/auditoria-credenciais/spec.md`.

Estado atual que molda a abordagem (`develop` após a US-13):

- **Login e senha fora do EventFlow.** Login, falha de login e troca de senha acontecem nas páginas do Keycloak (OIDC com PKCE). O IAM só vê a troca do código (`POST /api/iam/sessao`), a renovação e o logout (`DELETE /api/iam/sessao`, que chama `/protocol/openid-connect/logout` com o refresh token, como o cliente público `eventflow-spa`).
- **Papéis e bloqueio também.** A US-15 (em paralelo) atribui e remove papéis pela Admin API; a US-16 (futura) vai desabilitar contas. Nenhuma das duas grava auditoria (decisão compartilhada do épico E2).
- **Realm.** `eventsEnabled` e `adminEventsEnabled` estão desligados. A service account `eventflow-iam` tem `manage-users`, `view-users` e `query-users`. O IAM ainda não usa essa service account: `KEYCLOAK_CLIENT_ID` e `KEYCLOAK_CLIENT_SECRET` chegam pelo Compose, mas estão marcadas como reservadas.
- **Banco.** O usuário `iam` é dono do `iam_db` (`infra/postgres/init-databases.sh`), e o Flyway roda com ele na subida do serviço. Existem `V1__base.sql` e `V2__usuario.sql`; a `V3` é da US-15.
- **Verificado no Keycloak 26.8.2** (contêiner avulso, antes de escrever este design):
  - `GET /admin/realms/{realm}/events` e `/admin-events` aceitam `dateFrom` em milissegundos (inclusivo), `direction=asc`, `first`, `max` e `type` repetido. Cada evento tem `id` (UUID) e `time` (ms).
  - Um token de client credentials do `eventflow-iam` recebe `401` na Admin API (`Expected audience not available in the token`). O Keycloak 26.8 criou o escopo `kc-admin-api`, cujo mapper acrescenta a audiência da Admin API; com `scope=kc-admin-api` o token é aceito.
  - Login: `LOGIN` com `details.username`. Senha errada: `LOGIN_ERROR` com `userId` e `error=invalid_user_credentials`. E-mail desconhecido: `LOGIN_ERROR` sem `userId`, `error=user_not_found` e `details.username` com o e-mail.
  - Logout pelo endpoint OIDC com refresh token (o que o IAM faz): `LOGOUT` com `userId`, sem `username`; o IP é o de quem chamou o endpoint.
  - Troca de senha pelo usuário (ação obrigatória `UPDATE_PASSWORD`): o Keycloak emite **dois** eventos no mesmo instante, `UPDATE_PASSWORD` (obsoleto) e `UPDATE_CREDENTIAL` com `details.credential_type=password`.
  - Redefinição pelo Admin: admin event `ACTION` em `users/{id}/reset-password`.
  - Papéis: admin event `CREATE`/`DELETE` em `REALM_ROLE_MAPPING`, caminho `users/{id}/role-mappings/realm`, com a lista de papéis em `representation` (JSON).
  - Desabilitar: admin event `UPDATE` em `USER`, `users/{id}`, com `details.previous_enabled=true` e `details.updated_enabled=false`.
  - Força bruta: evento de usuário `USER_DISABLED_BY_TEMPORARY_LOCKOUT` (ou `..._PERMANENT_LOCKOUT`) com `details.num_failures`.

## Goals / Non-Goals

**Goals:**

- Uma única fonte para os seis tipos: os eventos do Keycloak. Cobre o que acontece nas páginas do Keycloak, no console de administração e nas chamadas da Admin API feitas por qualquer história, sem acoplar a auditoria ao código delas.
- Somente inclusão garantido pelo banco, não por convenção do código.
- Cada cenário da spec com teste automatizado, incluindo um teste de ponta a ponta contra o Keycloak real que gera os eventos de verdade.

**Non-Goals:**

- Mudar `USUARIO.estado` ou revogar sessões no bloqueio (US-16).
- Retenção, arquivamento ou exportação dos registros. A tabela cresce sem limite.
- Mostrar o nome do usuário na consulta (só e-mail e identificadores).
- Auditar papéis herdados por grupo (`GROUP_MEMBERSHIP`): o realm não usa grupos.

## Decisions

### D1. Importação periódica pela Admin API, não event listener nem gravação no IAM

Um worker do IAM lê os eventos do Keycloak pela Admin API a cada `AUDITORIA_INTERVALO` (padrão `30s`) e grava em `auditoria_credencial`.

**Conflito apontado com a arquitetura C4 (§5.1):** o diagrama de componentes do IAM ligava o caso de uso de sessão e o de organizadores ao de auditoria (`AUTH_UC --> AUD_UC`, `ORG_UC --> AUD_UC`), como se eles gravassem os registros. Com a fonte nos eventos do Keycloak (decisão compartilhada do épico E2), essas setas saem e entra `AUD_UC --> KC_CLI`; a linha do componente na tabela é atualizada.

*Alternativas descartadas:* (a) gravar no IAM quando ele mesmo age (sessão, US-15): não enxerga login, falha de login nem troca de senha, que acontecem no Keycloak; (b) SPI de event listener no Keycloak publicando no Kafka ou chamando o IAM: exige construir e empacotar um JAR no Keycloak, imagem customizada e um contrato novo; (c) ler o banco do Keycloak: viola "cada serviço é dono do seu banco". O custo da escolha é a latência (até um intervalo) e a dependência da retenção de eventos do Keycloak (D3).

### D2. Configuração de eventos no realm

| Atributo | Valor | Por quê |
|---|---|---|
| `eventsEnabled` | `true` | Guarda eventos de usuário |
| `enabledEventTypes` | `LOGIN`, `LOGIN_ERROR`, `LOGOUT`, `UPDATE_CREDENTIAL`, `USER_DISABLED_BY_TEMPORARY_LOCKOUT`, `USER_DISABLED_BY_PERMANENT_LOCKOUT` | Só o que vira auditoria. `UPDATE_PASSWORD` fica de fora porque duplica `UPDATE_CREDENTIAL` e está obsoleto |
| `eventsExpiration` | `604800` (7 dias) | Folga para o IAM ficar parado sem perder eventos |
| `adminEventsEnabled`, `adminEventsDetailsEnabled` | `true` | A representação traz os papéis e os detalhes trazem `previous_enabled`/`updated_enabled` |
| `attributes.adminEventsExpiration` | `604800` | Mesma retenção para admin events |

O cliente `eventflow-iam` ganha exatamente `"defaultClientScopes": ["web-origins", "acr", "profile", "roles", "basic", "email"]` e `"optionalClientScopes": ["kc-admin-api"]` (linhas idênticas às da US-15, decisão compartilhada). Os escopos padrão precisam ser declarados: quando o cliente declara só `optionalClientScopes`, o import do Keycloak 26.8.2 deixa os padrão vazios e os tokens do `eventflow-iam` saem sem `sub` e sem `realm_access` e o IAM pede `scope=kc-admin-api` no client credentials. Opcional e não padrão para que tokens desse cliente só carreguem a audiência da Admin API quando pedirem. Como a lista substitui os escopos opcionais padrão do realm, o `eventflow-iam` deixa de oferecer `address`, `phone`, `organization`, `offline_access` e `microprofile-jwt`, que ele não usa. A linha de `realm-management` da service account fica exatamente `["manage-users", "view-users", "query-users", "view-realm", "view-events"]` (decisão compartilhada com a US-15).

### D3. Cursor por fonte e idempotência pelo id do evento

- Tabela `auditoria_cursor (fonte PK, ultimo_evento_em, atualizado_em)` com uma linha por fonte (`USUARIO` para `/events`, `ADMIN` para `/admin-events`).
- Cada ciclo pede `dateFrom=<cursor em ms>&direction=asc&first=<n>&max=100`, paginando por `first` até vir uma página incompleta. Como `dateFrom` é inclusivo, os eventos do mesmo milissegundo do cursor são relidos; a coluna `keycloak_evento_id` é `UNIQUE` e o `INSERT ... ON CONFLICT DO NOTHING` descarta a releitura.
- O cursor avança para o maior `time` lido **depois** que todos os eventos do ciclo foram gravados, e nunca recua (`GREATEST`). Se o Keycloak falhar no meio, o cursor fica onde estava e o próximo ciclo relê tudo, sem duplicar.
- Eventos lidos que não viram registro (por exemplo, `UPDATE` de usuário sem desabilitar) também avançam o cursor.
- Sem cursor (primeira execução), lê desde o evento mais antigo que o Keycloak ainda guarda.
- Duas instâncias do IAM importando ao mesmo tempo não duplicam registros (restrição única) nem fazem o cursor recuar.

*Alternativa descartada:* cursor por id do evento. A API não filtra por id, só por data.

### D4. Classificação no domínio

O adaptador entrega ao domínio dois registros neutros, `UserEvent` (id, instante, tipo, conta, IP, erro, cliente, detalhes) e `AdminEvent` (id, instante, operação, tipo de recurso, caminho, papéis já extraídos do JSON, autor, IP, detalhes). O domínio (`AuditoriaCredencial.from(...)`) decide se o evento vira registro e monta `detalhes`:

| Evento do Keycloak | Registro | `detalhes` |
|---|---|---|
| `LOGIN` | `LOGIN` | `email`, `cliente` |
| `LOGIN_ERROR` | `FALHA_LOGIN` (sem conta se não houver `userId`) | `email`, `erro`, `cliente` |
| `LOGOUT` | `LOGOUT` | `cliente` |
| `UPDATE_CREDENTIAL` com `credential_type=password` | `TROCA_SENHA` | `origem=USUARIO`, `email`, `cliente` |
| `USER_DISABLED_BY_*_LOCKOUT` | `BLOQUEIO` | `motivo=FORCA_BRUTA`, `permanente`, `falhas` |
| admin `CREATE`/`DELETE` em `REALM_ROLE_MAPPING`/`CLIENT_ROLE_MAPPING` sob `users/{id}/` | `ALTERACAO_PAPEL` | `operacao=ATRIBUICAO`/`REMOCAO`, `papeis`, `autor` |
| admin `UPDATE` em `USER` com `updated_enabled=false` e `previous_enabled` diferente de `false` | `BLOQUEIO` | `motivo=ADMIN`, `autor` |
| admin `ACTION` em `users/{id}/reset-password` | `TROCA_SENHA` | `origem=ADMIN`, `autor` |
| qualquer outro | — | — |

`autor` é o id da conta que fez a chamada (`authDetails.userId`, que é a service account quando a ação vem do IAM). O IP de um admin event é o de quem chamou a Admin API. Se `details.previous_enabled`/`updated_enabled` não vierem (versão antiga do Keycloak), cai para `enabled=false` na representação.

Os nomes de chave de `detalhes` ficam em português, como os campos das respostas da API.

### D5. Tabela e somente inclusão (conflito com o modelo de dados)

`V4__auditoria_credencial.sql`:

```
auditoria_credencial(
  id uuid PK, usuario_id uuid NULL FK usuario(id), keycloak_id uuid NULL,
  tipo text CHECK (seis tipos), ip inet NULL, detalhes jsonb NOT NULL,
  ocorrido_em timestamptz NOT NULL, keycloak_evento_id text NOT NULL UNIQUE,
  registrado_em timestamptz NOT NULL DEFAULT now())
```

- **Colunas além do modelo:** `keycloak_id` (a conta do evento, sempre conhecida, mesmo sem perfil local, porque o `USUARIO` só nasce no primeiro `GET /api/iam/me`), `keycloak_evento_id` (idempotência) e `registrado_em` (quando o IAM importou, diferente de quando ocorreu). `usuario_id` é preenchido na importação quando já existe perfil para a conta.
- **IP:** gravado pela função `auditoria_credencial_ip(text)`, em PL/pgSQL, que devolve nulo para um valor que não seja IP, sem derrubar a importação. Um `CASE WHEN pg_input_is_valid(...) THEN ...::inet END` não serve: com o valor como parâmetro, o PostgreSQL pode avaliar o *cast* ao planejar a consulta e falhar mesmo no ramo não escolhido (verificado no `AuditoriaPersistenceIT`).
- **Somente inclusão:** o modelo diz que "o usuário de banco do serviço não tem permissão de alterar ou apagar". Isso não se sustenta aqui: o Flyway roda com o mesmo usuário `iam`, dono do banco e da tabela, e o dono pode sempre se devolver privilégios revogados. **Conflito apontado e resolvido** com gatilhos: `BEFORE UPDATE OR DELETE ... FOR EACH ROW` e `BEFORE TRUNCATE ... FOR EACH STATEMENT` que lançam exceção. Um `DROP TRIGGER` ainda é possível para o dono, mas só por uma migração versionada, que passa por revisão. A linha da regra em `docs/modelo-dados-conceitual.md` §4 é atualizada.
- A FK `usuario_id` não tem `ON DELETE SET NULL` (seria um `UPDATE` recusado pelo gatilho); um `USUARIO` com auditoria não pode ser apagado, o que é coerente com o modelo (contas são bloqueadas, não removidas).
- Índices em `ocorrido_em`, `(keycloak_id, ocorrido_em)` e `(tipo, ocorrido_em)`.

*Alternativa descartada:* separar usuário de migração e usuário de aplicação. Exige mudar o `init-databases.sh`, o Compose e todos os ITs, e vale para todos os serviços; fica como endurecimento futuro.

### D6. Consulta

`GET /api/iam/admin/auditoria?usuario&tipo&de&ate&page&size`:

- `usuario` com formato de UUID compara com `usuario_id` e `keycloak_id`; senão, é um e-mail (igualdade sem diferenciar maiúsculas) e casa com: registros cujo `detalhes.email` é esse e-mail; registros de contas cujo perfil (`usuario.email`) tem esse e-mail; registros de contas que já apareceram com esse e-mail em algum registro. A última regra é a que encontra o bloqueio e a alteração de papel (sem e-mail no evento) de quem nunca abriu o perfil.
- O `email` de cada item vem do perfil, senão de `detalhes.email`, senão do registro mais recente da mesma conta que tenha e-mail.
- `de` inclusivo e `ate` exclusivo, `OffsetDateTime` ISO-8601. Ordem `ocorrido_em DESC, id`. Resposta no formato de página já usado pelo Inventário (`itens`, `total`, `page`, `size`, `totalPages`). Erros de validação respondem `400` com `ProblemDetail`.
- A autorização vem do `SecurityConfig` compartilhado (copiado byte a byte), que exige `ROLE_ADMIN` em `/api/iam/admin/**` a partir de `realm_access.roles`.

### D7. Camadas e nomes

| Pacote | Classe | Papel |
|---|---|---|
| `domain` | `AuditoriaCredencial`, `TipoAuditoria`, `UserEvent`, `AdminEvent` | Registro, tipos e classificação dos eventos (D4) |
| `application` | `IdentityEventSource` (porta), `AuditoriaRepository` (porta), `AuditoriaService` (`importEvents`, `search`), `AuditoriaFiltro`, `Pagina`, `EventFeed` | Importação com cursor (D3) e consulta |
| `keycloak` | `KeycloakEventSource` | Client credentials com `scope=kc-admin-api`, token em cache até perto de expirar, leitura paginada, extração dos papéis do JSON |
| `persistence` | `JdbcAuditoriaRepository` | `INSERT ... ON CONFLICT DO NOTHING`, cursor com `GREATEST`, consulta dinâmica com parâmetros |
| `workers` | `AuditoriaImportWorker` | `@Scheduled(fixedDelayString = "${eventflow.auditoria.intervalo}")`; registra a falha em log e tenta no próximo ciclo |
| `api` | `AuditoriaController` | Rota, validação de parâmetros, `400` |
| `config` | `SchedulingConfig` | `@EnableScheduling` |

O `KeycloakEventSource` fica separado do `KeycloakRoleAdmin` da US-15 (decisão compartilhada); a consolidação dos dois clientes da Admin API é um passo seguinte.

### D8. Variáveis

A importação usa `KEYCLOAK_CLIENT_ID` e `KEYCLOAK_CLIENT_SECRET`, que o Compose já passava ao IAM, pelo mesmo bloco de configuração `eventflow.keycloak-admin` da US-15 (texto idêntico, para o merge sair limpo). Como na US-15, as duas não são obrigatórias na subida: `KEYCLOAK_CLIENT_ID` tem padrão `eventflow-iam` e, sem `KEYCLOAK_CLIENT_SECRET`, o serviço sobe, o `KeycloakEventSource` não chama o Keycloak e o worker registra um aviso a cada ciclo nomeando a variável. Na primeira versão deste design as duas eram obrigatórias em `RequiredEnvironmentVariables`; a mudança evita duas políticas diferentes para as mesmas variáveis depois do merge e evita mexer em todos os ITs que sobem o IAM. `AUDITORIA_INTERVALO` é opcional, com padrão `30s`, num bloco `eventflow.auditoria` próprio. O endereço da Admin API é `KEYCLOAK_URL` + `/admin` + o caminho do `KEYCLOAK_ISSUER_URI` (`/realms/eventflow`), e o endpoint de token é `KEYCLOAK_URL` + caminho do issuer + `/protocol/openid-connect/token`, como na US-13.

O registro `Pagina` de `application` é o mesmo da US-15 (copiado sem mudança); a rota responde por um registro próprio do controlador, que acrescenta `totalPages`.

### D9. SPA

`pages/admin/AuditoriaPage.tsx`, com `authRequest` do contexto (renova o token no `401`). Filtros num formulário (e-mail ou id, tipo em `<select>` com rótulos em português, datas de início e fim). As datas são dias no fuso do navegador: `de` = início do dia inicial, `ate` = início do dia seguinte ao final, então o fim é inclusivo para quem usa a tela. Tabela com data e hora (`pt-BR`), tipo, usuário (e-mail ou "—"), IP e um resumo legível de `detalhes`. `403` → "Acesso restrito a administradores."; sem sessão → convite para entrar, sem chamada à API. A rota entra em `routes.tsx` logo depois de `/admin`; `auth/*`, `Layout.tsx` e `pages/pages.tsx` não mudam (US-14).

### D10. Testes

- **Unitários:** classificação do domínio (cada linha da tabela de D4 e os eventos ignorados), `AuditoriaService` com Mockito (cursor só avança depois de gravar, falha do provedor não avança, página cheia pede a próxima), `KeycloakEventSource` contra um servidor HTTP local (parâmetros, token com `kc-admin-api`, cache do token, extração de papéis), `AuditoriaController` com `@WebMvcTest` (`400`, `401`, `403`, formato da página).
- **`AuditoriaPersistenceIT`** (PostgreSQL): `UPDATE`, `DELETE` e `TRUNCATE` recusados; inserção repetida ignorada; IP inválido gravado como nulo; filtros por e-mail, id, tipo e período; cursor que não recua.
- **`AuditoriaKeycloakIT`** (Keycloak 26.8.2, PostgreSQL, Redis e IAM reais, `AUDITORIA_INTERVALO=1s`): gera de verdade login, senha errada, e-mail desconhecido, logout pelo `DELETE /api/iam/sessao`, troca de senha pela ação obrigatória, redefinição pelo Admin, atribuição e remoção de papel, desabilitar e reabilitar, e força bruta (com `failureFactor` reduzido no contêiner de teste); espera a importação e consulta pela rota com um token `ADMIN` real. Também reinicia o IAM e verifica que nada duplica. As chamadas à Admin API que preparam os cenários ficam numa classe nova (`KeycloakAdminTestClient`); os formulários reutilizam o `KeycloakTestRealm` sem editá-lo.
- **Vitest:** cenários da página.

## Risks / Trade-offs

- [IP do logout é o do IAM] O logout da SPA chega ao Keycloak pelo IAM, então o evento `LOGOUT` traz o IP do IAM, não o do navegador. → Documentado. Repassar o IP do cliente exigiria o Keycloak confiar em `X-Forwarded-For` vindo do IAM, o que abre espaço para falsificação; fica para depois.
- [Latência] Um evento aparece na consulta até um intervalo depois (30 s). → Aceitável para investigação; o intervalo é configurável.
- [Retenção do Keycloak] Se o IAM ficar parado mais que 7 dias, eventos expiram antes de serem importados. → Retenção de 7 dias e um aviso no log quando a importação falha.
- [Ordem de eventos no mesmo milissegundo] A paginação por `first` com `dateFrom` fixo depende de ordem estável para eventos com o mesmo `time`. → Releitura idempotente; no pior caso um evento cai no ciclo seguinte, porque o cursor só avança até o maior `time` lido.
- [Bloqueio repetido] Um `UPDATE` que envia `enabled=false` para uma conta já desabilitada não gera registro quando o Keycloak informa `previous_enabled`; sem esse detalhe (fallback), geraria. → O Keycloak 26.8 informa.
- [Conflitos com US-14 e US-15] Arquivos compartilhados: `SecurityConfig` (idêntico nas três), realm (mesma linha da service account; o escopo `kc-admin-api` também será necessário à US-15), `routes.tsx` (linhas distintas), `RequiredEnvironmentVariables` e ITs que sobem o IAM (duas variáveis novas), e `BaseServiceIT` (histórico do Flyway). → Resolução descrita no PR.

## Migration Plan

- Banco novo: `V1`, `V2`, (`V3` da US-15), `V4`. Na branch desta história, sem a `V3`, o Flyway aplica `V4` depois de `V2` normalmente (`outOfOrder` desligado só impede versões **menores** que a última aplicada). Se a US-17 for integrada antes da US-15, um banco que já aplicou a `V4` recusaria a `V3` da US-15 depois (`outOfOrder` desligado). Por isso a ordem de merge recomendada é **US-15 antes da US-17**; se a ordem se inverter, quem integrar a US-15 depois precisa recriar os bancos de desenvolvimento ou renumerar.
- O realm só é importado num Keycloak sem o realm `eventflow` (estratégia `IGNORE_EXISTING`). Num ambiente local existente: `docker compose down -v` ou ligar eventos e o escopo pelo console.
- Reverter: remover o worker e a rota; a tabela pode ficar (somente inclusão), ou ser removida por uma migração nova que derrube os gatilhos.
