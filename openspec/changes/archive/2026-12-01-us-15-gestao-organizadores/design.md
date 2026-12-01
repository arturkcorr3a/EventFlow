# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/gestao-organizadores/spec.md`.

Estado atual que molda a abordagem (`develop` em 00fc0aa, depois da US-13):

- **IAM:** camadas `api`/`application`/`domain`/`persistence`/`keycloak` verificadas pelo `ArchitectureTest`. O `UsuarioService.syncProfile` cria ou atualiza o `USUARIO` a partir das claims do token. O `KeycloakIdentityProvider` fala com os endpoints OIDC do realm por `RestClient`, com timeouts de 2 s e 5 s, a partir de `KEYCLOAK_URL` mais o caminho do `KEYCLOAK_ISSUER_URI`. A migração mais recente é a `V2__usuario.sql`.
- **Segurança:** o `SecurityConfig` do IAM hoje só exige um JWT válido. A US-14, a US-15 e a US-17 combinaram uma versão comum (arquivo compartilhado, copiado byte a byte) que converte `realm_access.roles` em `ROLE_*` e exige `ADMIN` em `/api/iam/admin/**`.
- **Keycloak:** o cliente confidencial `eventflow-iam` já tem service account com `manage-users`, `view-users` e `query-users` em `realm-management`. O Compose já passa `KEYCLOAK_CLIENT_ID=eventflow-iam` e `KEYCLOAK_CLIENT_SECRET` ao IAM, marcadas como reservadas para a US-15.
- **Inventário:** `/api/inventario/organizador/**` já exige `ROLE_ORGANIZADOR` (spec `eventos`). Os papéis só são lidos do JWT, que vale 5 minutos.
- **SPA:** o `AuthProvider` expõe `authRequest`, que põe o bearer e renova a sessão num `401`. As páginas de organizador tratam `403` com mensagem própria. A US-14 está mexendo em `auth/`, `Layout.tsx` e `pages/pages.tsx` ao mesmo tempo.

## Goals / Non-Goals

**Goals:**

- O estado da solicitação e o papel no Keycloak nunca divergem de forma duradoura, mesmo com falhas e decisões concorrentes.
- Cada cenário da spec coberto por teste automatizado, incluindo um fluxo com Keycloak real (atribuir e remover o papel e conferir o token).
- Não tocar no que pertence à US-14 (conversor de papéis nos outros serviços, `auth/` da SPA, menu) e à US-17 (eventos do realm, auditoria).

**Non-Goals:**

- Gravar auditoria: a US-17 lê os eventos de administração do Keycloak, que já registram a alteração do papel.
- Encerrar as sessões do organizador suspenso: o papel sai na próxima renovação (até 5 minutos). Revogação imediata fica com a US-16.
- Cache do token da service account ou do papel no IAM.
- Consolidar os clientes da Admin API da US-15 e da US-17.

## Decisions

### D1. Estados e transições

| De \ Ação | aprovar | suspender |
|---|---|---|
| `PENDENTE` | `APROVADO` | `SUSPENSO` |
| `APROVADO` | `409` | `SUSPENSO` |
| `SUSPENSO` | `APROVADO` | `409` |

Os estados seguem o modelo de dados (`PENDENTE`, `APROVADO`, `SUSPENSO`). O checklist do Trello (US-15.1) fala em "Pendente, Ativo, Suspenso"; prevalece o modelo, e o conflito fica apontado aqui e no PR. Suspender uma pendente funciona como recusa, sem precisar de um estado `RECUSADO` fora do modelo. Aprovar uma suspensa é a reativação. `decidido_em` guarda a última decisão. As transições ficam no `domain` (`Organizador.aprovar(now)`, `Organizador.suspender(now)`), que lança `TransicaoInvalidaException`.

*Alternativa descartada:* transições idempotentes (aprovar uma aprovada responde `200`). Esconderia do Admin que outra pessoa já decidiu.

### D2. CNPJ como objeto de valor

`Cnpj.parse(String)` no `domain`: remove `.`, `/`, `-` e espaços, passa para maiúsculas e exige `^[0-9A-Z]{12}[0-9]{2}$`, rejeita todos os caracteres iguais e confere os dois dígitos verificadores pelo módulo 11, com o valor de cada caractere igual ao código ASCII menos 48. Para CNPJs só numéricos, o cálculo é o tradicional. Para os alfanuméricos (Receita Federal, emitidos a partir de julho de 2026), é a regra oficial. Aceitar já os dois evita um retrabalho certo.

A unicidade fica no banco (`UNIQUE (cnpj)`) e é traduzida para `409 CNPJ_DUPLICADO`. Também há uma verificação prévia, que dá a mensagem certa no caso comum. A restrição única resolve a corrida entre duas solicitações simultâneas.

### D3. Banco: `V3__organizador.sql`

```sql
CREATE TABLE organizador (
    id            uuid        PRIMARY KEY,
    usuario_id    uuid        NOT NULL UNIQUE REFERENCES usuario (id),
    razao_social  text        NOT NULL,
    cnpj          text        NOT NULL UNIQUE,
    contato       text        NOT NULL,
    estado        text        NOT NULL CHECK (estado IN ('PENDENTE', 'APROVADO', 'SUSPENSO')),
    solicitado_em timestamptz NOT NULL,
    decidido_em   timestamptz
);
CREATE INDEX organizador_estado_solicitado_em ON organizador (estado, solicitado_em);
```

A V4 é da US-17. Os nomes das restrições são os padrões do PostgreSQL (`organizador_cnpj_key`, `organizador_usuario_id_key`), usados pelo repositório para distinguir CNPJ repetido de segunda solicitação.

### D4. Consistência entre o banco e o Keycloak: Keycloak primeiro, gravação condicional e compensação

Para aprovar ou suspender:

1. Lê a solicitação e calcula a transição no `domain` (`409` se não for permitida, `404` se não existir).
2. Altera o papel no Keycloak (atribui ou remove `ORGANIZADOR` do `keycloak_id` do responsável). Se falhar, responde `503 PROVEDOR_INDISPONIVEL` e nada foi gravado.
3. Grava com `UPDATE organizador SET estado = :novo, decidido_em = :agora WHERE id = :id AND estado = :anterior`. Se nenhuma linha mudar (outra decisão foi gravada entre os passos 1 e 3) ou a gravação lançar erro, faz a compensação: relê o estado gravado e ajusta o papel a ele (atribui se `APROVADO`, remove nos demais). Se nem a releitura funcionar, devolve o papel ao que era antes da decisão. Depois responde `409 TRANSICAO_INVALIDA` (concorrência) ou propaga o erro (`500`).

As operações de papel do Keycloak são idempotentes: atribuir um papel que o usuário já tem, ou remover um que ele não tem, responde `204`. Por isso, repetir uma decisão que falhou converge. Se a compensação também falhar, o IAM registra um `ERROR` com o id da solicitação e o papel esperado. O Admin corrige repetindo a ação que reflete o estado gravado. A divergência fica a favor do estado gravado, que é o que a tela mostra.

Com decisões concorrentes (aprovar e suspender a mesma pendente), só um `UPDATE` condicional vence. A compensação do perdedor só acontece depois que o `UPDATE` dele falhou, ou seja, depois que o vencedor já alterou o papel e gravou. Ela é, portanto, a última operação sobre o papel, e ajusta o papel ao estado do vencedor. Em qualquer intercalação, o papel final corresponde ao estado gravado. Ajustar ao estado gravado, em vez de aplicar a operação inversa, também cobre o caso de suspender uma pendente: o inverso de "remover" seria "atribuir", o que daria o papel a quem nunca foi aprovado.

*Alternativas descartadas:*

- **Banco primeiro, Keycloak depois:** um Keycloak fora do ar deixaria `APROVADO` sem papel até alguém perceber.
- **Transação aberta (`SELECT … FOR UPDATE`) durante a chamada HTTP:** serializa as decisões sem compensação, mas prende uma conexão e um lock por até 7 s quando o Keycloak está lento.
- **Outbox e worker de sincronização:** consistência eventual robusta, mas é infraestrutura demais para uma ação manual e rara de um Admin. O modelo de dados registra que o IAM não tem `OUTBOX`.

### D5. Cliente da Admin API (`KeycloakRoleAdmin`)

- **Porta** `application/RoleAdmin` com `grant(UUID keycloakId, Papel papel)` e `revoke(UUID keycloakId, Papel papel)`, que lançam `IdentityProviderUnavailableException` em qualquer falha. Reaproveita a exceção da US-13, porque o efeito para quem chama é o mesmo: o provedor não atendeu, e a requisição pode ser repetida.
- **Adaptador** `keycloak/KeycloakRoleAdmin`: `POST {KEYCLOAK_URL}{caminho do realm}/protocol/openid-connect/token` com `grant_type=client_credentials`, `client_id=KEYCLOAK_CLIENT_ID` e `client_secret=KEYCLOAK_CLIENT_SECRET`. Depois, `GET {KEYCLOAK_URL}/admin{caminho do realm}/roles/{papel}` para obter a representação do papel e `POST` ou `DELETE` em `/admin{caminho do realm}/users/{id}/role-mappings/realm` com `[papel]`. O caminho do realm vem do `KEYCLOAK_ISSUER_URI`, como na US-13. Os timeouts são os mesmos (2 s e 5 s).
- **Sem cache** do token da service account: são três chamadas por decisão, uma ação manual e rara. Fica como melhoria quando a US-16 e a US-17 consolidarem o cliente.
- **Permissões:** a linha da service account fica `["manage-users", "view-users", "query-users", "view-realm", "view-events"]`, combinada com a US-17. `view-realm` é o que permite ler o papel em `/roles/{papel}`, e `manage-users` permite mapear papéis a usuários. `view-events` é da US-17.
- **Audiência da Admin API (descoberta na implementação):** desde o Keycloak 26.8, a Admin API só aceita tokens com a audiência dela, que vem do client scope `kc-admin-api`. Sem esse escopo, o token de client credentials do `eventflow-iam`, mesmo com os papéis certos de `realm-management`, recebe `401` ("Expected audience not available in the token"). Por isso o cliente `eventflow-iam` ganha `"optionalClientScopes": ["kc-admin-api"]`, e o `KeycloakRoleAdmin` pede o token com `scope=kc-admin-api`. Declarar `optionalClientScopes` no import zera os escopos padrão do cliente, e os tokens sairiam sem `sub`, `email` e papéis. Então o cliente também declara `"defaultClientScopes": ["web-origins", "acr", "profile", "roles", "basic", "email"]`, os mesmos que ele recebia do realm. As duas linhas saem do combinado original com a US-17, foram autorizadas e registradas no `DECISOES.md` compartilhado, e a US-17 aplica as mesmas. O escopo é opcional, e não padrão, para que só quem o pede (a service account) receba um token aceito pela Admin API.
