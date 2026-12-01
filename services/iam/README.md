# IAM

Identidade e acesso. Integra o provedor de identidade externo (Keycloak), aplica o controle de acesso por papel (Cliente, Organizador, Operador, Admin), guarda o refresh token em armazenamento chave-valor, audita o uso de credenciais, cadastra organizadores e permite ao Admin gerir contas e papéis. Os tokens JWT emitidos aqui são validados por todas as rotas dos demais serviços.

## Estrutura

Projeto Spring Boot gerado a partir de [`services/_template`](../_template/) com `scripts/new-service.sh`. Os pacotes em `src/main/java/br/pucrs/eventflow/iam/` seguem as camadas da [arquitetura C4](../../docs/arquitetura-c4.md) (seção 5):

| Pacote | Papel |
|---|---|
| `api` | Controladores HTTP/WebSocket, sob o prefixo `/api/iam` |
| `application` | Casos de uso e portas de saída |
| `domain` | Regras de negócio em Java puro (alvo da cobertura mínima de 70%) |
| `persistence` | Acesso ao banco `iam_db` e ao Redis |
| `keycloak` | Chamadas aos endpoints de token e logout do Keycloak e à Admin API (papéis, contas e eventos), com o token da service account num componente comum (`KeycloakAdminToken`) |
| `messaging` | Consumidores e produtores Kafka |
| `workers` | Tarefas agendadas |
| `config` | Configuração do Spring |

O teste `ArchitectureTest` (ArchUnit) impede dependências fora dessas regras.

Nomes: só os termos de domínio ficam em português (por exemplo, `Reserva`, `Pedido`, `EstadoReserva`), alinhados ao [modelo de dados](../../docs/modelo-dados-conceitual.md). O resto do código (classes técnicas, métodos, variáveis, testes, comentários e mensagens de log) fica em inglês, como em `ReservaRepository` e `PedidoController`.

## Configuração

| Variável | Obrigatória | Padrão | Uso |
|---|---|---|---|
| `DB_URL` | Sim | — | URL JDBC do banco `iam_db` |
| `DB_USER` | Sim | — | Usuário do banco |
| `DB_PASSWORD` | Sim | — | Senha do banco |
| `PORT` | Não | `8081` | Porta HTTP |
| `KEYCLOAK_ISSUER_URI` | Sim | — | Emissor esperado no `iss` do JWT (`http://localhost:8180/realms/eventflow`) |
| `KEYCLOAK_JWK_SET_URI` | Sim | — | Endereço das chaves públicas (JWKS) do realm, usado para validar a assinatura do JWT |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | Sim | — | Redis das sessões (`iam:refresh:*`) |
| `KEYCLOAK_URL` | Sim | — | Endereço do Keycloak visto pelo IAM (`http://keycloak:8080` no Compose). Os endpoints de token e logout são esse endereço seguido do caminho do `KEYCLOAK_ISSUER_URI` |
| `KEYCLOAK_SPA_CLIENT_ID` | Sim | — | Cliente com que a SPA faz login (`eventflow-spa`); o IAM troca o código e renova a sessão em nome dele |
| `SESSAO_COOKIE_SECURE` | Não | `false` | Marca o cookie de sessão como `Secure`. Deve ser `true` atrás de HTTPS; fica `false` só porque o ambiente local usa HTTP |
| `KEYCLOAK_CLIENT_ID` | Não | `eventflow-iam` | Cliente confidencial cuja service account usa a Admin API do Keycloak para dar e tirar o papel `ORGANIZADOR` (US-15), gerir contas (US-16) e ler os eventos (US-17) |
| `KEYCLOAK_CLIENT_SECRET` | Para a Admin API | vazio | Segredo desse cliente (`KEYCLOAK_IAM_CLIENT_SECRET` no `.env` da raiz). Sem ele, o serviço sobe, mas aprovar, suspender e as rotas de gestão de usuários respondem `503`, e o log nomeia a variável |

Sem uma variável obrigatória, o serviço não sobe e informa qual está faltando (`RequiredEnvironmentVariables`). Valores de exemplo estão em [`.env.example`](.env.example).

As migrações ficam em `src/main/resources/db/migration` e são aplicadas pelo Flyway na subida. A `V1__base.sql` não cria tabelas; as novas migrações começam em `V2`.

## Executar localmente

O [`docker-compose.yml`](../../docker-compose.yml) da raiz sobe o serviço com o banco e as demais dependências (passo a passo no [README da raiz](../../README.md#ambiente-local)):

```bash
docker compose up -d --wait iam
curl http://localhost:8081/actuator/health
```

Para rodar o serviço fora do contêiner (pela IDE ou com o Maven), suba as dependências pelo Compose e pare o contêiner do serviço, que usa a mesma porta. O [`.env.example`](.env.example) já aponta para o PostgreSQL do Compose:

```bash
docker compose up -d --wait iam && docker compose stop iam
set -a; source .env.example; set +a
./mvnw spring-boot:run
```

Os logs saem em JSON (formato ECS), uma linha por entrada.

## Perfil do usuário (US-12)

Toda rota, exceto o Actuator e as de sessão, exige um access token JWT emitido pelo realm `eventflow` do Keycloak, no cabeçalho `Authorization: Bearer`. O IAM confere a assinatura pelas chaves públicas do realm, o emissor e a expiração; sem token válido, a resposta é `401`.

| Rota | Resposta |
|---|---|
| `GET /api/iam/me` | Perfil de quem chama: `id`, `nome`, `email`, `estado`, `papeis` (só `CLIENTE`, `ORGANIZADOR`, `OPERADOR` e `ADMIN`, lidos do token) e `criadoEm`. No primeiro acesso, cria o registro em `usuario`; nos seguintes, atualiza nome e e-mail com os valores do token |

O cadastro e o login não passam pelo IAM: acontecem nas páginas do Keycloak, abertas pela SPA com PKCE ([`infra/keycloak/README.md`](../../infra/keycloak/README.md)).

Para testar a rota pelo terminal, crie uma conta pela SPA ou pela página do Keycloak e peça um token pelo cliente `eventflow-iam`, que aceita usuário e senha (só para testes; a SPA não usa esse fluxo). Com o Keycloak avulso de `infra/keycloak/README.md`, o segredo é `iam-client-secret-dev`:

```bash
TOKEN=$(curl -s -X POST http://localhost:8180/realms/eventflow/protocol/openid-connect/token \
  -d grant_type=password -d client_id=eventflow-iam -d client_secret=iam-client-secret-dev \
  -d scope=openid -d username=ana@example.com -d password='sua-senha' | jq -r .access_token)

curl -H "Authorization: Bearer $TOKEN" http://localhost:8081/api/iam/me
```

## Auditoria de credenciais (US-17)

O IAM guarda em `auditoria_credencial` os eventos de credenciais registrados pelo próprio Keycloak, inclusive os das páginas de login e de conta e os feitos pela Admin API ou pelo console de administração. Um worker lê, a cada `AUDITORIA_INTERVALO`, `/admin/realms/eventflow/events` e `/admin-events` com a service account do `eventflow-iam` (client credentials com o escopo `kc-admin-api`), a partir de um cursor por fonte gravado em `auditoria_cursor`. O id do evento do Keycloak é único na tabela, então reler um evento não duplica o registro. A configuração dos eventos no realm está em [`infra/keycloak/README.md`](../../infra/keycloak/README.md#eventos-de-credenciais-us-17).

| Evento do Keycloak | `tipo` | `detalhes` |
|---|---|---|
| `LOGIN` | `LOGIN` | `email`, `cliente` |
| `LOGIN_ERROR` | `FALHA_LOGIN` (sem conta quando o e-mail não existe) | `email`, `erro` (`invalid_user_credentials`, `user_not_found`...), `cliente` |
| `LOGOUT` (inclusive o `DELETE /api/iam/sessao`) | `LOGOUT` | `cliente` |
| `UPDATE_CREDENTIAL` de senha / admin `reset-password` | `TROCA_SENHA` | `origem` (`USUARIO` ou `ADMIN`), `autor` |
| Admin: papel atribuído ou removido de um usuário | `ALTERACAO_PAPEL` | `operacao` (`ATRIBUICAO`/`REMOCAO`), `papeis`, `autor` |
| Admin: conta ativa desabilitada / bloqueio por força bruta | `BLOQUEIO` | `motivo` (`ADMIN`/`FORCA_BRUTA`), `autor` ou `falhas` |

- **Somente inclusão:** gatilhos recusam `UPDATE`, `DELETE` e `TRUNCATE` em `auditoria_credencial`, mesmo para o usuário `iam`, dono da tabela.
- **IP:** o que o Keycloak viu. No login e na falha de login é o do navegador; no logout pela SPA é o do IAM, que chama o endpoint de logout; nas ações administrativas é o de quem chamou a Admin API.
- **Configuração:** a importação usa `KEYCLOAK_CLIENT_ID` e `KEYCLOAK_CLIENT_SECRET` (o mesmo cliente da US-15). Sem o segredo, o serviço sobe, mas a importação não roda e o log avisa a cada ciclo. `AUDITORIA_INTERVALO` (opcional, padrão `30s`) é a pausa entre duas importações. A tabela vem da `V4__auditoria_credencial.sql`, que roda depois da `V3` da US-15.
- **Latência:** um evento aparece na consulta até um intervalo depois (30 s por padrão). O Keycloak guarda os eventos por 7 dias; se o IAM ficar parado mais que isso, os mais antigos se perdem.

| Rota | Parâmetros | Resposta |
|---|---|---|
| `GET /api/iam/admin/auditoria` (papel `ADMIN`) | `usuario` (e-mail, sem diferenciar maiúsculas, ou id do perfil ou da conta no Keycloak), `tipo`, `de` (inclusivo) e `ate` (exclusivo) em ISO-8601 com fuso, `page` (padrão `0`), `size` (padrão `20`, máximo `100`) | `200` com `{itens, total, page, size, totalPages}`, do mais recente para o mais antigo; cada item tem `id`, `tipo`, `ocorridoEm`, `ip`, `usuarioId`, `keycloakId`, `email` e `detalhes`. `400` com parâmetro inválido, `401` sem token, `403` sem o papel `ADMIN` |

Os testes são o `AuditoriaPersistenceIT` (PostgreSQL) e o `AuditoriaKeycloakIT`, que sobe o Keycloak com o realm de `infra/keycloak/`, gera cada tipo de evento de verdade e consulta pela rota (cerca de 40 s). O filtro por e-mail encontra os registros com esse e-mail e todos os da conta que o usa (pelo perfil ou por outro registro), inclusive alterações de papel e bloqueios, que não trazem e-mail. Para testar pelo terminal com o Keycloak avulso de `infra/keycloak/README.md`, dê o papel `ADMIN` a uma conta pelo console e peça um token como na seção do perfil:

```bash
curl -H "Authorization: Bearer $TOKEN" \
  "http://localhost:8081/api/iam/admin/auditoria?usuario=ana@example.com&tipo=FALHA_LOGIN&de=2026-12-01T00:00:00-03:00"
```

## Sessão (US-13)

O IAM é quem guarda a sessão da SPA. A SPA faz o login no Keycloak com PKCE, mas, em vez de trocar o código pelos tokens, envia o código ao IAM. O IAM faz a troca, guarda o refresh token do Keycloak no Redis e devolve à SPA só o access token (5 minutos) e um cookie de sessão. O refresh token nunca chega ao navegador.

| Rota | Entrada | Resposta |
|---|---|---|
| `POST /api/iam/sessao` | JSON `{code, codeVerifier, redirectUri}` do retorno do login | `200` com `{accessToken, expiresIn}` e o cookie; `400` sem algum campo; `401` com código inválido ou verifier errado |
| `POST /api/iam/sessao/renovacao` | Cookie de sessão | `200` com novo `{accessToken, expiresIn}` e **novo** valor de cookie (o anterior deixa de valer); `401` sem sessão válida, apagando o cookie; `503` com o Keycloak fora do ar, mantendo a sessão |
| `DELETE /api/iam/sessao` | Cookie de sessão | `204`, apagando o cookie. Revoga a sessão no Redis e no Keycloak; uma renovação posterior responde `401`. Idempotente |

- **Cookie:** `eventflow_sessao`, `HttpOnly`, `SameSite=Strict`, `Path=/api/iam/sessao`, `Max-Age` igual à validade da sessão e `Secure` conforme `SESSAO_COOKIE_SECURE`. O valor é aleatório (256 bits).
- **Redis:** chave `iam:refresh:<SHA-256 do valor do cookie>`, com JSON `{refreshToken, sub}` e TTL igual ao `refresh_expires_in` do Keycloak (até 30 minutos sem renovação, no máximo 10 horas após o login). O valor do cookie não é gravado.
- **Sem bearer:** as rotas de sessão autenticam pelo cookie e não leem o `Authorization`, porque a renovação acontece justamente quando o access token expirou. O gateway, que valida o JWT na borda desde a US-14, também deixa essas rotas de fora.

Para testar pelo terminal, conclua um login pela SPA (`npm run dev`) e copie o cookie `eventflow_sessao` das ferramentas do navegador:

```bash
curl -i -X POST --cookie "eventflow_sessao=<valor>" http://localhost:8080/api/iam/sessao/renovacao
docker compose exec redis redis-cli --no-auth-warning -a "$REDIS_PASSWORD" --scan --pattern 'iam:refresh:*'
```

## Gestão de organizadores (US-15)

Uma produtora pede o credenciamento como organizadora, e o Admin aprova ou suspende. O estado fica em `organizador` (`V3__organizador.sql`), e o papel `ORGANIZADOR` fica no Keycloak, que o põe no JWT. O Inventário exige esse papel para cadastrar e publicar eventos.

| Rota | Quem | Resposta |
|---|---|---|
| `POST /api/iam/organizadores` | Usuário autenticado | JSON `{razaoSocial, cnpj, contato}`. `201` com a solicitação `PENDENTE`; `400` `SOLICITACAO_INVALIDA` (com `campos`) ou `CNPJ_INVALIDO`; `409` `CNPJ_DUPLICADO` ou `SOLICITACAO_EXISTENTE` (uma por usuário) |
| `GET /api/iam/organizadores/me` | Usuário autenticado | `200` com a própria solicitação; `404` `SOLICITACAO_NAO_ENCONTRADA` |
| `GET /api/iam/admin/organizadores?estado=&page=&size=` | `ADMIN` | `200` com `{itens, total, page, size, totalPages}`, da mais antiga para a mais nova; `estado` é `PENDENTE`, `APROVADO` ou `SUSPENSO` (opcional); `size` de 1 a 100 (padrão 20); `400` `REQUISICAO_INVALIDA` fora disso |
| `POST /api/iam/admin/organizadores/{id}/aprovar` | `ADMIN` | `PENDENTE` ou `SUSPENSO` → `APROVADO` e atribui o papel. `200`; `404`; `409` `TRANSICAO_INVALIDA` se já aprovada; `503` `PROVEDOR_INDISPONIVEL` |
| `POST /api/iam/admin/organizadores/{id}/suspender` | `ADMIN` | `PENDENTE` ou `APROVADO` → `SUSPENSO` e remove o papel. `200`; `404`; `409` se já suspensa; `503` |

- **Solicitação:** cada item traz `id`, `razaoSocial`, `cnpj` (14 caracteres, sem máscara), `contato`, `estado`, `solicitadoEm`, `decididoEm` e `responsavel` (`nome`, `email`). Os erros têm o formato `{codigo, mensagem, campos?}`, como no Inventário.
- **CNPJ:** aceito com ou sem máscara, numérico ou alfanumérico (formato da Receita Federal a partir de julho de 2026), com os dígitos verificadores conferidos. A restrição única no banco também barra duas solicitações simultâneas com o mesmo CNPJ.
- **Papéis:** `/api/iam/admin/**` exige `ADMIN` em `realm_access.roles` (`SecurityConfig`, comum à US-14). Sem token, a resposta é `401`; sem o papel, `403`.
- **Consistência com o Keycloak:** a decisão altera o papel no Keycloak primeiro e só depois grava o estado, com um `UPDATE` condicionado ao estado lido. Se o Keycloak falhar, nada é gravado (`503`). Se a gravação falhar ou outra decisão chegar antes, o papel é ajustado ao estado gravado (design D4 da US-15). As operações de papel são idempotentes, então repetir uma decisão converge.
- **Admin API:** token de client credentials do `eventflow-iam` com `scope=kc-admin-api` (exigência do Keycloak 26.8), leitura do papel e inclusão ou exclusão em `/admin/realms/eventflow/users/{id}/role-mappings/realm` ([`infra/keycloak/README.md`](../../infra/keycloak/README.md)).
- **Quando vale:** o papel entra ou sai no próximo access token do usuário. A SPA renova o token antes de ele expirar, então isso leva até 5 minutos, ou acontece de imediato num novo login. Um organizador suspenso ainda publica com o token que já tem até ele expirar.

Para testar pelo terminal com o Keycloak avulso de `infra/keycloak/README.md`, dê o papel `ADMIN` a uma conta pelo console e peça os tokens pelo `eventflow-iam`, como na seção do perfil:

```bash
curl -X POST -H "Authorization: Bearer $TOKEN_PRODUTORA" -H 'Content-Type: application/json' \
  -d '{"razaoSocial":"Produtora Sul Ltda","cnpj":"11.222.333/0001-81","contato":"51 99999-0000"}' \
  http://localhost:8081/api/iam/organizadores
curl -H "Authorization: Bearer $TOKEN_ADMIN" 'http://localhost:8081/api/iam/admin/organizadores?estado=PENDENTE'
curl -X POST -H "Authorization: Bearer $TOKEN_ADMIN" http://localhost:8081/api/iam/admin/organizadores/<id>/aprovar
```

## Gestão de usuários (US-16)

O Admin busca as contas do Keycloak, dá e tira os papéis `OPERADOR` e `ADMIN` e bloqueia ou desbloqueia contas. As contas e os papéis vêm do Keycloak, que é a fonte de verdade; o `iam_db` só guarda a cópia do estado em `usuario.estado`. Todas as rotas exigem `ADMIN` (`401` sem token, `403` sem o papel).

| Rota | Resposta |
|---|---|
| `GET /api/iam/admin/usuarios?busca=&page=&size=` | `200` com `{itens, total, page, size, totalPages}`; cada item traz `id` (o id da conta no Keycloak, o `sub` dos tokens), `nome`, `email`, `estado` (`ATIVO` ou `BLOQUEADO`) e `papeis` (só os da plataforma, efetivos). `busca` (até 100 caracteres) casa trechos do nome, do sobrenome, do e-mail ou do login, e todas as palavras precisam casar; vazia, lista todas. `size` de 1 a 100 (padrão 20). `400` `REQUISICAO_INVALIDA` fora disso |
| `PUT /api/iam/admin/usuarios/{id}/papeis/{papel}` | Atribui `OPERADOR` ou `ADMIN`. `204` (idempotente) |
| `DELETE /api/iam/admin/usuarios/{id}/papeis/{papel}` | Remove `OPERADOR` ou `ADMIN`. `204` (idempotente) |
| `POST /api/iam/admin/usuarios/{id}/bloquear` | Desabilita a conta, encerra as sessões dela no Keycloak e marca `usuario.estado = BLOQUEADO` (se houver perfil). `204` |
| `POST /api/iam/admin/usuarios/{id}/desbloquear` | Habilita a conta e marca `ATIVO`. `204` |

- **Erros** (`{codigo, mensagem}`): `400` `REQUISICAO_INVALIDA` (papel desconhecido, id que não é UUID, página ou busca inválidas); `404` `USUARIO_NAO_ENCONTRADO`; `422` `PAPEL_NAO_GERENCIAVEL` para `ORGANIZADOR` (muda só pelo credenciamento da US-15, junto com o estado da solicitação) e `CLIENTE` (papel padrão do realm); `409` `PROPRIA_CONTA` quando o Admin tenta tirar o próprio `ADMIN` ou bloquear a própria conta, o que garante que sempre resta um Admin; `503` `PROVEDOR_INDISPONIVEL`.
- **Ordem:** o Keycloak muda primeiro e o banco depois. Se o Keycloak falhar, nada é gravado (`503`); se o `logout` falhar depois de a conta ser desabilitada, ela continua desabilitada e repetir o bloqueio resolve. Se a gravação de `usuario.estado` falhar, a habilitação volta ao que era no Keycloak (design D4 e D5 da US-16).
- **Efeito do bloqueio:** o login é recusado, e a próxima renovação da sessão (`POST /api/iam/sessao/renovacao`) responde `401` e apaga o cookie, porque o Keycloak recusa o refresh token. A chave `iam:refresh:` dessa sessão some nessa renovação ou pelo TTL. **O access token já emitido continua válido até expirar (no máximo 5 minutos)**, porque cada serviço o valida localmente. Depois do desbloqueio, a pessoa precisa entrar de novo: as sessões encerradas não voltam.
- **Auditoria:** as alterações de papel viram `ALTERACAO_PAPEL` e o bloqueio vira `BLOQUEIO` (motivo `ADMIN`) pela importação da US-17, com a service account como autor. O desbloqueio não gera registro.
- **Busca:** cada página custa uma contagem, uma lista e uma leitura de papéis por conta no Keycloak.

Para testar pelo terminal com o Keycloak avulso, use o token de uma conta `ADMIN`, como na seção anterior:

```bash
curl -H "Authorization: Bearer $TOKEN_ADMIN" 'http://localhost:8081/api/iam/admin/usuarios?busca=maria&size=10'
curl -i -X PUT -H "Authorization: Bearer $TOKEN_ADMIN" http://localhost:8081/api/iam/admin/usuarios/<id>/papeis/OPERADOR
curl -i -X POST -H "Authorization: Bearer $TOKEN_ADMIN" http://localhost:8081/api/iam/admin/usuarios/<id>/bloquear
curl -i -X POST -H "Authorization: Bearer $TOKEN_ADMIN" http://localhost:8081/api/iam/admin/usuarios/<id>/desbloquear
```

## Verificações

| Comando | O que faz |
|---|---|
| `./mvnw spotless:apply` | Formata o código (google-java-format) |
| `./mvnw spotless:check checkstyle:check` | Lint, como na pipeline |
| `./mvnw test` | Testes unitários e regras de arquitetura |
| `./mvnw verify` | Unitários, integração com Testcontainers (requer Docker) e cobertura do domínio. O `KeycloakRealmIT`, o `SessaoKeycloakIT`, o `OrganizadorKeycloakIT`, o `UsuarioKeycloakIT` e o `AuditoriaKeycloakIT` sobem o Keycloak com o realm de `infra/keycloak/` e levam cerca de 20 s cada |
| `docker build -t eventflow-iam .` | Imagem do serviço |
