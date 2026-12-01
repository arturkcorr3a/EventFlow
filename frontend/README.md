# Front-end

SPA usada por clientes, organizadores, operadores e administradores, em React com TypeScript (Vite). As telas e o mapa de navegação estão no [Figma](https://www.figma.com/design/l8cGIRQNOdE1IAtMQbvBh2/EventFlow-%C2%B7-Mockups).

## Estrutura

| Caminho | Conteúdo |
|---|---|
| `src/app/routes.tsx` | Rotas da SPA, todas dentro do layout comum |
| `src/app/Layout.tsx` | Cabeçalho com a marca e a navegação, e a página atual |
| `src/pages/` | Páginas; as que ainda são provisórias ficam em `pages.tsx`, até a história de cada tela |
| `src/api/client.ts` | Cliente HTTP único para o API Gateway |
| `src/auth/` | Login com o Keycloak (OIDC com PKCE) e sessão da SPA |

Nomes no código: só os termos de domínio ficam em português (`CatalogoPage`, `EventoPage`, `IngressosPage`); o resto do código fica em inglês. Os textos exibidos ao usuário e as URLs ficam em português.

Rotas: `/` (catálogo), `/eventos/:eventoId`, `/login`, `/auth/callback` (retorno do Keycloak), `/perfil`, `/credenciamento`, `/reservas/:reservaId` (reserva temporária com a contagem regressiva do prazo, US-24, e o botão de desistir, US-25), `/meus-ingressos`, `/organizador`, `/operador`, `/admin`, `/admin/organizadores`, `/admin/usuarios` e `/admin/auditoria`. Qualquer outro caminho mostra "Página não encontrada".

## Autenticação

O cadastro e o login acontecem nas páginas do Keycloak, e a SPA nunca recebe a senha. Em `/login`, "Entrar" e "Criar conta" redirecionam ao realm `eventflow` pelo fluxo de código de autorização com PKCE (S256), como o cliente público `eventflow-spa`. "Criar conta" acrescenta `prompt=create`, que abre direto o formulário de cadastro. O Keycloak devolve o navegador para `/auth/callback`. Ali a SPA confere o `state` e envia o código e o `code_verifier` ao IAM (`POST /api/iam/sessao`), que faz a troca e inicia a sessão. Depois a SPA volta à página em que o login começou.

| Arquivo | Papel |
|---|---|
| `src/auth/config.ts` | `createOidcClient()`: cliente OIDC (`oidc-client-ts`) que monta o pedido de autorização e lê o retorno |
| `src/auth/AuthProvider.tsx` | Mantém a sessão; envolve o router em `main.tsx` |
| `src/auth/context.ts` | `useAuth()`: `user` (nome, access token e papéis, `null` sem sessão, `undefined` enquanto restaura), `login(returnTo)`, `register(returnTo)`, `completeLogin()`, `authRequest()` e `logout()` |

| `src/auth/roles.ts`, `src/auth/RoleGuard.tsx` | Papéis lidos do access token e guarda de rotas por papel (US-14) |

### Papéis e guarda de rotas (US-14)

- `user.roles` traz os papéis da plataforma (`CLIENTE`, `ORGANIZADOR`, `OPERADOR`, `ADMIN`) lidos de `realm_access.roles` do access token, atualizados a cada renovação. Servem só para a interface: quem decide é a API, que responde `401` ou `403`.
- A guarda funciona por prefixo de caminho, no `Layout`, sem mexer em `routes.tsx`: `/admin` e abaixo exigem `ADMIN`, `/organizador` e abaixo exigem `ORGANIZADOR`, `/operador` e abaixo exigem `OPERADOR`. Uma rota nova sob esses prefixos já nasce protegida. Sem sessão, aparece "Acesso restrito" com o botão "Entrar"; sem o papel, "Acesso negado". Nenhum papel substitui outro.
- O cabeçalho mostra "Organizador" e "Meus eventos" só a quem tem `ORGANIZADOR`, "Operador" só a `OPERADOR` e "Administração" só a `ADMIN`. A página `/admin` é um hub com links para "Organizadores", "Usuários" e "Auditoria de credenciais".
- Nos testes, o usuário padrão de `createTestAuth` tem os quatro papéis; para testar a autorização, passe `roles`.

### Sessão (US-13)

- O refresh token fica no IAM. O navegador guarda só o cookie de sessão `HttpOnly`, que nenhum script lê, e a SPA guarda o access token só em memória. Nenhum token vai para o `localStorage` nem para o `sessionStorage`, que guarda apenas o pedido de login em andamento (`state` e `code_verifier`).
- Ao carregar a página, a SPA pede uma renovação (`POST /api/iam/sessao/renovacao`, com o cookie). Assim a sessão sobrevive a um recarregamento e vale em outras abas. Se a renovação responder `401`, não há sessão.
- A SPA renova o access token (5 minutos) 30 segundos antes de ele expirar. Uma chamada que recebe `401` também dispara uma renovação e é repetida uma vez. Chamadas simultâneas compartilham uma única renovação. Se a renovação falhar, a sessão acaba na SPA.
- "Sair", no cabeçalho, chama `DELETE /api/iam/sessao` e encerra a sessão na SPA mesmo que o IAM não responda.

Para chamar uma API em nome do usuário, use `authRequest`, que põe o `Authorization` e cuida da renovação:

```ts
const { authRequest } = useAuth()
const perfil = await authRequest<Perfil>('/api/iam/me')
```

| Variável de build | Padrão | Uso |
|---|---|---|
| `VITE_OIDC_AUTHORITY` | `http://localhost:8180/realms/eventflow` | Realm do Keycloak (emissor OIDC) |
| `VITE_OIDC_CLIENT_ID` | `eventflow-spa` | Cliente público da SPA no realm |

Para testar o login localmente, suba o Keycloak ([`infra/keycloak/README.md`](../infra/keycloak/README.md)) e rode `npm run dev`. Abra http://localhost:5173/login, escolha "Criar conta" e preencha o formulário: a SPA volta autenticada, com o seu nome no cabeçalho. O endereço `http://localhost:5173/*` já está entre os redirecionamentos aceitos pelo realm. Como a troca do código passa pelo IAM, o login também precisa do IAM, do Redis e do gateway em execução (`docker compose up -d --wait gateway`). Para ver a renovação, deixe a página aberta por mais de 5 minutos e confira, nas ferramentas do navegador, as chamadas a `/api/iam/sessao/renovacao`.

## Catálogo público

`/` lista os eventos publicados com busca por nome e filtros de cidade, categoria e período (`src/pages/catalogo/CatalogoPage.tsx`), e `/eventos/:eventoId` mostra o evento com o lote vigente, o preço e a disponibilidade de cada setor (`EventoPage.tsx`). As duas são públicas: não exigem sessão nem enviam `Authorization`. As chamadas ficam em `src/api/catalogo.ts`.

## Rastreamento de navegação (US-41)

O SDK `src/api/telemetria.ts` mantém um `sessaoId` em `sessionStorage`, enfileira eventos de navegação (`trackVisualizacaoEvento`, `trackSelecaoAssento`, `trackInicioCheckout`) sem bloquear a interface e envia lotes para `POST /api/telemetria/navegacao` com `keepalive: true` quando a fila atinge 10 itens, após 2 s ou quando a aba fica oculta (`visibilitychange` / `pagehide`). O `Layout` conecta o access token da sessão quando autenticado; falhas de rede ou HTTP são ignoradas silenciosamente. A `EventoPage` já rastreia `VISUALIZACAO_EVENTO` ao carregar o evento.

## Auditoria de credenciais (US-17)

`/admin/auditoria` (`src/pages/admin/AuditoriaPage.tsx`) consulta `GET /api/iam/admin/auditoria` com `authRequest` e mostra os registros numa tabela paginada (data e hora, tipo em português, usuário, IP e um resumo dos detalhes), do mais recente para o mais antigo. Os filtros são usuário (e-mail ou identificador), tipo e período; as datas são dias no fuso do navegador, e o dia final entra na busca (a SPA envia `ate` como o início do dia seguinte). A montagem da consulta e os rótulos ficam em `src/api/auditoria.ts`. A página não olha os papéis do usuário: quem não é Admin recebe `403` da API e vê "Acesso restrito a administradores." (guarda de rotas e menu por papel são da US-14).

## Painel operacional (US-44)

`/operador` (papel `OPERADOR`, chamando `GET /api/telemetria/operador/painel`) e `/admin/operacional` (papel `ADMIN`, linkado em `/admin`, chamando `GET /api/telemetria/admin/painel`) renderizam `src/pages/operador/OperadorDashboardPage.tsx` (cliente em `src/api/painelOperacional.ts`) com atualização automática a cada 5 s, seletor de janela (15/30/60 min), indicadores de vazão, latência p95, taxa de erros, lag Kafka, Outbox e DLQ, gráficos de barras e tabelas de saúde dos serviços e lag por consumidor.

## Telas do Organizador

| Rota | Página | O que faz |
|---|---|---|
| `/organizador` | `src/pages/organizador/OrganizadorDashboardPage.tsx` | Painel de vendas em tempo real (US-43): seleciona entre os eventos do próprio Organizador, mostra ingressos vendidos, receita, conversão, reservas, gráfico de vendas por minuto e ocupação por setor, com assinatura WebSocket (`src/api/painelOrganizador.ts`) para atualização sem recarregar |
| `/organizador/eventos` | `src/pages/organizador/EventosPage.tsx` | Lista paginada dos eventos do usuário, com o estado de cada um |
| `/organizador/eventos/novo` | `EventoFormPage.tsx` | Formulário de criação (o evento nasce em rascunho) |
| `/organizador/eventos/:eventoId` | `EventoFormPage.tsx` | Edição do rascunho, envio da imagem e ações Publicar, Encerrar e Cancelar evento |
| `/organizador/eventos/:eventoId/lotes` | `LotesPage.tsx` | Lotes do evento: lista com situação (Em venda, Aguardando, Esgotado, Encerrado), criação e remoção com confirmação; sem mapa, aponta para o editor do mapa |
| `/organizador/eventos/:eventoId/mapa` | `MapaPage.tsx` | Editor do mapa: setores de pista e numerados por grade, total calculado, importação de JSON colado e erros da API (`400` com problemas, `409` de assento em uso) |

As chamadas ficam em `src/api/eventos.ts`. Os erros da API aparecem junto dos campos (`400`), como lista de pendências (`422` na publicação) ou como mensagem; fora de `RASCUNHO` o formulário é somente leitura. O link "Meus eventos" do cabeçalho e as próprias páginas aparecem só para quem tem o papel `ORGANIZADOR` (US-14); se a API ainda assim responder `403` (papel removido durante a sessão), a página mostra "Você não tem permissão de Organizador.". A publicação é recusada enquanto faltar imagem, data futura, mapa ou lote, e a página lista o que falta.

## Credenciamento de organizadores (US-15)

| Rota | Página | O que faz |
|---|---|---|
| `/credenciamento` | `src/pages/CredenciamentoPage.tsx` | A produtora envia razão social, CNPJ e contato e acompanha a situação (Em análise, Aprovada, Suspensa). CNPJ inválido ou repetido aparece em mensagem própria, sem apagar o formulário. Há um link para ela em "Meu perfil" |
| `/admin/organizadores` | `src/pages/admin/OrganizadoresPage.tsx` | O Admin lista as solicitações (padrão: pendentes; filtro por situação; paginação) e aprova ou suspende cada uma. A lista é recarregada depois de cada decisão |

As chamadas ficam em `src/api/organizadores.ts` e passam pelo `authRequest`, que renova a sessão num `401`. As páginas não leem os papéis da sessão: quem não é Admin recebe `403` da API e vê "Acesso negado: esta página é exclusiva de administradores." O papel `ORGANIZADOR` chega no próximo access token depois da aprovação (até 5 minutos, ou ao entrar de novo).

## Gestão de usuários (US-16)

`/admin/usuarios` (`src/pages/admin/UsuariosPage.tsx`) busca as contas por nome ou e-mail (`GET /api/iam/admin/usuarios`, 20 por página, com "Anterior" e "Próxima") e mostra nome, e-mail, papéis e situação ("Ativa" ou "Bloqueada"). Cada linha oferece "Tornar Operador" ou "Remover Operador", "Tornar Admin" ou "Remover Admin" e "Bloquear" ou "Desbloquear", conforme a conta; depois de cada ação a lista é recarregada. O papel `ORGANIZADOR` só aparece, porque muda pelo credenciamento.

As chamadas ficam em `src/api/usuarios.ts`, pelo `authRequest`. A página não esconde as ações da própria conta: a API recusa tirar o próprio Admin ou bloquear a si mesmo (`409 PROPRIA_CONTA`), e a página mostra a mensagem. Também há mensagens para `503` (provedor indisponível), `404` e `422`. Em `403`, mostra "Acesso negado: esta página é exclusiva de administradores." O papel novo chega no próximo access token da pessoa (até 5 minutos), e o bloqueio impede o login e a renovação da sessão na hora.

## Cliente HTTP

Toda chamada de API usa `api.request` de `src/api/client.ts`, que prefixa o caminho com a URL do gateway, envia e recebe JSON e aceita cabeçalhos por chamada:

```ts
import { api } from '../api/client'

const pedido = await api.request<Pedido>('/api/checkout/pedidos', {
  method: 'POST',
  body: { reservaId },
  headers: { 'Idempotency-Key': chave },
})
```

Um `FormData` em `body` segue como `multipart` (o navegador define o `boundary`), como no envio de imagens.

Resposta fora de 2xx vira `ApiError` (com `status` e `body`); falha de rede vira `NetworkError`, sem status.

A URL do gateway vem de `VITE_API_URL` no **build** (padrão `http://localhost:8080`). Para mudar em desenvolvimento, copie [`.env.example`](.env.example) para `.env`.

## Comandos

| Comando | O que faz |
|---|---|
| `npm install` | Instala as dependências |
| `npm run dev` | Servidor de desenvolvimento em http://localhost:5173 |
| `npm run lint` | ESLint, como na pipeline |
| `npm test` | Testes (Vitest e Testing Library) |
| `npm run build` | Checagem de tipos e build de produção em `dist/` |
| `docker build --build-arg VITE_API_URL=http://localhost:8080 -t eventflow-spa .` | Imagem com Nginx, que devolve o `index.html` para as rotas da SPA, com `HEALTHCHECK` (`wget` na página inicial, por `127.0.0.1`: o Nginx só escuta em IPv4) |

No [`docker-compose.yml`](../docker-compose.yml) da raiz, a SPA é servida em http://localhost:3000 (a porta 5173 fica livre para o `npm run dev`), com `VITE_API_URL=http://localhost:8080`.

A pipeline publica a imagem no GHCR como `ghcr.io/arturkcorr3a/eventflow-frontend`, com as tags `develop` e `sha-<commit>` a cada merge em `develop` e `pacote-N-vM` nas entregas ([`docs/pipeline-desenvolvimento.md`](../docs/pipeline-desenvolvimento.md)). Ela é construída sem `--build-arg`, então usa os padrões de build: `VITE_API_URL=http://localhost:8080` e o Keycloak em `http://localhost:8180`, os endereços do Compose no host.
