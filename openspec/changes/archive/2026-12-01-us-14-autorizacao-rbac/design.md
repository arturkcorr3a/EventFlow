# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/autorizacao-rbac` e no delta de `specs/spa-base`.

Estado de `develop` (00fc0aa) que molda a abordagem:

- **IAM:** resource server com `SecurityConfig` em duas cadeias: a de sessão (`/api/iam/sessao/**`, sem bearer, US-13) e a geral (`authenticated()`), sem conversor de papéis.
- **Inventário:** resource server com o conversor `realm_access.roles` → `ROLE_*` dentro do `SecurityConfig`, rotas públicas (catálogo, imagens, saúde) e `/api/inventario/organizador/**` exigindo `ORGANIZADOR`. `EventoService`, `MapaService` e `LoteService` buscam o evento por `id` e `organizadorUsuarioId` (`doDono`) e lançam `EventoNaoEncontradoException` (`404`) quando o dono é outro, como pede o requisito "Organizador só acessa os próprios eventos" da spec `eventos`.
- **Checkout, Emissão e Telemetria:** esqueletos sem controladores e sem Spring Security. O Compose já lhes passa `KEYCLOAK_ISSUER_URI` e `KEYCLOAK_JWK_SET_URI` (âncora `x-keycloak-env`), assim como ao gateway.
- **Gateway:** Spring Cloud Gateway reativo; CORS por `globalcors`, `ServiceUnavailableFilter` global; não lê as variáveis do Keycloak.
- **Realm:** papéis `CLIENTE`, `ORGANIZADOR`, `OPERADOR`, `ADMIN`; o papel padrão (`default-roles-eventflow`) é composto e inclui `CLIENTE`, então todo usuário tem `CLIENTE` no token.
- **SPA:** `AuthUser` com `name` e `accessToken`; `Layout.tsx` mostra todos os links a todos; `routes.tsx` lista as rotas sem agrupamento; páginas do Organizador tratam sozinhas a falta de sessão (`LoginRequired`) e o `403` da API.
- **Trabalho em paralelo:** US-15 e US-17 saem do mesmo `develop` e seguem `DECISOES.md` (scratchpad compartilhado): as três branches copiam o mesmo `SecurityConfig` do IAM, US-14 é dona do conversor de papéis nos demais serviços, de `frontend/src/auth/*`, `Layout.tsx` e `pages/pages.tsx`.

## Goals / Non-Goals

**Goals:**

- Uma única matriz papel × rota, igual nos cinco serviços, que cubra automaticamente as rotas que as próximas histórias criarem sob os prefixos de papel.
- Cada critério de aceitação com teste automatizado, sem subir o Compose compartilhado.
- Merge limpo com US-15 e US-17 nos arquivos compartilhados.

**Non-Goals:**

- Autorização por atributo além da propriedade do evento (por exemplo, o comprador só ver os próprios pedidos: fica com as histórias de Checkout e Emissão).
- Autenticação do handshake WebSocket (`/ws/**`, US-37) e dos webhooks de pagamento (`/api/checkout/webhooks/**`, E5).
- Biblioteca Java compartilhada.

## Decisions

### D1. Matriz por prefixo de caminho, sem hierarquia de papéis

| Rota | Exige |
|---|---|
| `/actuator/health` (todos), `/api/inventario/catalogo/**`, `/api/inventario/imagens/**`, `/api/iam/sessao/**` (cookie) | nada |
| `/api/<servico>/admin/**` | `ADMIN` |
| `/api/<servico>/organizador/**` (Inventário, Checkout, Emissão, Telemetria) | `ORGANIZADOR` |
| `/api/<servico>/operador/**` (Inventário, Checkout, Emissão, Telemetria) | `OPERADOR` |
| qualquer outra rota | token válido, de qualquer papel |

O prefixo `/organizador/` já é o padrão do Inventário (US-18 a US-20), e o `DECISOES.md` fixou `/api/iam/admin/**` para Admin; estender o padrão aos três papéis torna a regra previsível e testável antes de existirem controladores: o Spring Security decide antes do despacho, então uma rota ainda inexistente responde `401`/`403` conforme a matriz, e `404` só depois de autorizada.

`ADMIN` não herda os outros papéis, coerente com a spec `eventos` ("`ADMIN` e `OPERADOR` não substituem `ORGANIZADOR`"). Um Admin que precise operar a portaria recebe também `OPERADOR` (US-16). A guarda da SPA segue a mesma regra.

"Qualquer outra rota" exige só autenticação, não `CLIENTE`: como `CLIENTE` vem do papel padrão, exigir `CLIENTE` não mudaria nada para pessoas e só bloquearia contas de serviço, que ainda não chamam essas rotas. A história que criar uma rota de comprador pode restringi-la se precisar.

*Alternativas descartadas:* anotações `@PreAuthorize` por método (espalham a matriz pelos controladores e não protegem rotas futuras por padrão); hierarquia `ADMIN > ORGANIZADOR > CLIENTE` (contraria a spec `eventos` e mistura governança com operação).

### D2. Conversor de papéis copiado em cada serviço

Cada serviço é um projeto Maven independente (`openspec/config.yaml`), sem módulo comum. O conversor tem dez linhas e fica dentro do `SecurityConfig` de cada serviço, idêntico ao do Inventário: `realm_access.roles` vira `ROLE_<papel>`; token sem a claim não tem authority. Os testes de integração de cada serviço exercitam o conversor com tokens reais.

*Conflito apontado:* o item US-14.1 do checklist no Trello fala em "biblioteca ou filtro comum de validação de JWT". A biblioteca exigiria publicar um artefato Maven ou um projeto multi-módulo, o que contraria a independência dos serviços definida no `config.yaml` e na `arquitetura-c4.md`. Fica a cópia, com a mesma estrutura em todos, e a consolidação como passo futuro, se a duplicação incomodar.

### D3. Checkout, Emissão e Telemetria como resource servers

Mesma receita do IAM/Inventário (D4 da US-12): starter `spring-boot-starter-security-oauth2-resource-server` (e o `-test` nos testes), `issuer-uri` e `jwk-set-uri` a partir das variáveis, com padrão vazio e as duas incluídas em `RequiredEnvironmentVariables` (o serviço recusa subir sem elas). Com as duas definidas, as chaves vêm do `jwk-set-uri` e o `iss` é conferido contra o `issuer-uri`, sem discovery na subida. Sessão stateless, CSRF desligado, `/actuator/**` e `/error` liberados.

### D4. IAM: só a cópia do `SecurityConfig` compartilhado

O arquivo é copiado byte a byte de `e2-shared/SecurityConfig.java`, como farão US-15 e US-17, e não recebe as regras de `organizador/**` e `operador/**` porque o IAM não tem essas rotas (a solicitação de credenciamento da US-15 fica em `/api/iam/organizadores/**`, que é "qualquer token válido"). Se um dia surgir uma rota de papel no IAM, o arquivo compartilhado é que deve mudar. Os testes de `401`/`403` em `/api/iam/admin/**` ficam num arquivo novo (`AdminAuthorizationIT`), para não disputar linhas com as outras branches.

### D5. Propriedade do evento: `404`, como já está

A spec `eventos` já decide `404` para o evento de outro Organizador ("para não revelar que o identificador existe"), e `LoteService` e `MapaService` seguem o mesmo `doDono`. Mudar para `403` revelaria a existência do evento e contrariaria uma spec já entregue, então a US-14 mantém `404`. O que faltava era cobertura: os testes existentes verificam `GET`, `PUT`, `/cancelar` e `/imagem` (este aceitando `415`), mas não `/publicar`, `/encerrar` nem a imagem com multipart válido. Um teste novo (`PropriedadeEventoIT`) passa por todas as rotas de escrita com um intruso e confere que nada mudou.

### D6. Gateway valida o token quando ele vem, sem aplicar papéis

A `arquitetura-c4.md` (§8, decisão 4, e a descrição do contêiner) diz que o gateway "valida a assinatura e expiração do JWT na borda para rejeitar tráfego não autenticado cedo". A US-14 implementa assim:

- Um `GlobalFilter` (`JwtValidationFilter`) decodifica o bearer com `NimbusReactiveJwtDecoder` (JWKS em cache, validadores padrão de expiração mais o de emissor). Token rejeitado (`BadJwtException`) → `401` com `WWW-Authenticate: Bearer error="invalid_token"`; qualquer outra falha do decodificador, que é a de obter o JWKS (o `NimbusReactiveJwtDecoder` deixa escapar o erro de conexão do `WebClient` sem embrulhá-lo em `JwtException`) → `503`; sem `Authorization: Bearer` → segue.
- `/api/iam/sessao` e abaixo ficam de fora: a SPA pode mandar um token vencido justamente na renovação (mesmo motivo da cadeia própria no IAM, US-13).
- **Por que `GlobalFilter` e não o Spring Security WebFlux:** no Spring Cloud Gateway o CORS do `globalcors` é aplicado pelo `RoutePredicateHandlerMapping`, antes dos filtros globais. Um `401` emitido por um filtro global já sai com `Access-Control-Allow-Origin`, e a SPA consegue ler o status e renovar a sessão (requisito "Renovação automática na SPA" da US-13). Com o Spring Security WebFlux, o `401` nasceria num `WebFilter` anterior ao CORS do gateway, e o navegador o veria como erro de rede, a menos que se duplicasse a configuração de CORS na cadeia de segurança. Também evita a autoconfiguração de segurança reativa (usuário em memória, CSRF), que o gateway não usa.
- Dependência: só `spring-security-oauth2-jose` (versão do BOM do Spring Boot), sem starter.
- Variáveis: `KEYCLOAK_ISSUER_URI` e `KEYCLOAK_JWK_SET_URI`, que o Compose já passa ao gateway, com padrões locais (`http://localhost:8180/realms/eventflow` e o `.../protocol/openid-connect/certs`), como as demais variáveis do gateway.

**O gateway não aplica a matriz de papéis** e não barra requisição sem token: as duas coisas exigiriam repetir no gateway a lista de rotas públicas e de prefixos de cada serviço, que é do serviço dono da rota. Os serviços continuam validando tudo (defesa em profundidade).

*Conflito apontado:* a `arquitetura-c4.md` fala em rejeitar "tráfego não autenticado" no gateway. A US-14 rejeita na borda o token inválido; a requisição sem token chega ao serviço, que responde `401` se a rota não for pública. A linha de estado da §9 registra isso.

*Alternativas descartadas:* não validar no gateway (contraria a decisão 4 da arquitetura sem ganho além de simplicidade); Spring Security WebFlux com `cors()` replicando o `globalcors` (duas fontes de verdade para o CORS); aplicar a matriz também no gateway (duplicação).

### D7. SPA: papéis do token, guarda por prefixo no layout

- `AuthUser.roles: Papel[]`, onde `Papel = 'CLIENTE' | 'ORGANIZADOR' | 'OPERADOR' | 'ADMIN'`, lidos de `realm_access.roles` do access token na mesma decodificação que já extrai o nome (sem checar assinatura: é só para exibição; a API decide). A cada renovação, os papéis acompanham o novo token.
- `frontend/src/auth/roles.ts`: `requiredRole(pathname)` (prefixo exato ou seguido de `/`, então `/organizadores-parceiros` não casa com `/organizador`) e `canAccess(user, pathname)`.
- `frontend/src/auth/RoleGuard.tsx`: envolve o `<Outlet />` do `Layout`. Sem papel exigido → página; sessão sendo restaurada → "Carregando…"; sem sessão → título "Acesso restrito" e botão "Entrar" com retorno ao caminho atual; sem o papel → "Acesso negado" com link para o catálogo. Assim `routes.tsx` não muda e as rotas da US-15 (`/admin/organizadores`) e da US-17 (`/admin/auditoria`) ficam protegidas ao entrar.
- `Layout.tsx`: os links fixos passam pelo mesmo `canAccess`, então menu e guarda nunca divergem. "Meus eventos" vem por último, como hoje.
- `AdminPage` vira um hub com os dois links do `DECISOES.md`.
- **Testes:** o usuário padrão do `createTestAuth` passa a ter os quatro papéis, para que os testes de página (inclusive os das US-15 e US-17, depois do merge) continuem sendo sobre a página. A opção `roles` deixa cada teste de autorização escolher os papéis. A mudança em `src/test/auth.ts` é localizada (opção nova, campo do token), sem mexer no fim do arquivo, onde as outras branches acrescentam helpers.

*Alternativa descartada:* rotas aninhadas por papel em `routes.tsx` (`{ path: '/admin', element: <RequireRole/>, children: [...] }`): reestruturaria o arquivo que as três branches editam e conflitaria em todas as linhas.

### D8. Testes por cenário

| Cenários | Teste |
|---|---|
| Validação do JWT, papéis, Admin, Organizador/Operador, demais rotas, saúde (Checkout, Emissão, Telemetria) | `AuthorizationIT` em cada serviço: PostgreSQL em Testcontainers, servidor JWKS de teste (como o `PerfilIT`), tokens assinados |
| Os mesmos no Inventário, mais catálogo público | `AuthorizationIT` do Inventário (reusa `ApiTestKit`) |
| Propriedade do evento | `PropriedadeEventoIT` do Inventário |
| Admin no IAM e token rejeitado no IAM | `AdminAuthorizationIT` do IAM |
| Gateway: válido, rejeitado, sem token, sessão, CORS no 401 | `JwtValidationTest` do gateway (WireMock nos serviços e no JWKS, helper `TestRealm`) e o caso de `RoutingTest` que envia `Authorization`, agora com token válido |
| Gateway: JWKS fora do ar | `JwksUnavailableTest` (JWKS apontando para porta fechada) |
| SPA: guarda, papéis, menu, hub | Vitest em `src/auth/RoleGuard.test.tsx` e `src/app/routes.test.tsx` |

## Risks / Trade-offs

- [Conversor e regras copiados em cinco serviços podem divergir] → mesma estrutura em todos e um `AuthorizationIT` por serviço com a matriz completa; divergência quebra o teste do serviço.
- [Validação dupla (gateway e serviço) custa CPU] → o JWKS fica em cache nos dois lados e a verificação RS256 é barata; o ganho é barrar token forjado antes de abrir conexão com o serviço.
- [Rotas futuras de webhook e WebSocket caem em "token válido"] → registrado como fora do escopo; as histórias E5 e US-37 liberam essas rotas com a própria autenticação.
- [A guarda da SPA é só interface] → a autorização de verdade está nos serviços; a guarda evita mostrar telas inúteis.
- [Usuário padrão dos testes com todos os papéis esconde testes que deveriam usar um papel só] → os testes de autorização passam `roles` explicitamente; os de página não tratam de papel.
- [Conflitos de merge] → `SecurityConfig` do IAM idêntico nas três branches; os PRs #28–#30 mexem nas regras do `SecurityConfig` do Inventário, vizinhas das linhas novas de `admin/**` e `operador/**` (resolução: manter as duas regras); `routes.test.tsx` pode conflitar com rotas novas das US-15/17 na lista `PAGES`.

## Migration Plan

Sem migração de dados. Na subida, Checkout, Emissão e Telemetria passam a exigir `KEYCLOAK_ISSUER_URI` e `KEYCLOAK_JWK_SET_URI`, que o Compose já define; quem roda os serviços fora do Compose precisa defini-las (`.env.example` atualizado). Rollback: reverter o PR.
