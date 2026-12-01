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

Rotas: `/` (catálogo), `/eventos/:eventoId`, `/login`, `/auth/callback` (retorno do Keycloak), `/perfil`, `/credenciamento`, `/meus-ingressos`, `/organizador`, `/operador`, `/admin` e `/admin/organizadores`. Qualquer outro caminho mostra "Página não encontrada".

## Autenticação

O cadastro e o login acontecem nas páginas do Keycloak, e a SPA nunca recebe a senha. Em `/login`, "Entrar" e "Criar conta" redirecionam ao realm `eventflow` pelo fluxo de código de autorização com PKCE (S256), como o cliente público `eventflow-spa`. "Criar conta" acrescenta `prompt=create`, que abre direto o formulário de cadastro. O Keycloak devolve o navegador para `/auth/callback`. Ali a SPA confere o `state` e envia o código e o `code_verifier` ao IAM (`POST /api/iam/sessao`), que faz a troca e inicia a sessão. Depois a SPA volta à página em que o login começou.

| Arquivo | Papel |
|---|---|
| `src/auth/config.ts` | `createOidcClient()`: cliente OIDC (`oidc-client-ts`) que monta o pedido de autorização e lê o retorno |
| `src/auth/AuthProvider.tsx` | Mantém a sessão; envolve o router em `main.tsx` |
| `src/auth/context.ts` | `useAuth()`: `user` (nome e access token, `null` sem sessão, `undefined` enquanto restaura), `login(returnTo)`, `register(returnTo)`, `completeLogin()`, `authRequest()` e `logout()` |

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

## Telas do Organizador

| Rota | Página | O que faz |
|---|---|---|
| `/organizador/eventos` | `src/pages/organizador/EventosPage.tsx` | Lista paginada dos eventos do usuário, com o estado de cada um |
| `/organizador/eventos/novo` | `EventoFormPage.tsx` | Formulário de criação (o evento nasce em rascunho) |
| `/organizador/eventos/:eventoId` | `EventoFormPage.tsx` | Edição do rascunho, envio da imagem e ações Publicar, Encerrar e Cancelar evento |
| `/organizador/eventos/:eventoId/lotes` | `LotesPage.tsx` | Lotes do evento: lista com situação (Em venda, Aguardando, Esgotado, Encerrado), criação e remoção com confirmação; sem mapa, aponta para o editor do mapa |
| `/organizador/eventos/:eventoId/mapa` | `MapaPage.tsx` | Editor do mapa: setores de pista e numerados por grade, total calculado, importação de JSON colado e erros da API (`400` com problemas, `409` de assento em uso) |

As chamadas ficam em `src/api/eventos.ts`. Os erros da API aparecem junto dos campos (`400`), como lista de pendências (`422` na publicação) ou como mensagem; fora de `RASCUNHO` o formulário é somente leitura. O link "Meus eventos" do cabeçalho aparece para quem tem sessão; quem não é Organizador recebe `403` da API e vê "Você não tem permissão de Organizador." (esconder menus por papel é da US-14). A publicação é recusada enquanto faltar imagem, data futura, mapa ou lote, e a página lista o que falta.

## Credenciamento de organizadores (US-15)

| Rota | Página | O que faz |
|---|---|---|
| `/credenciamento` | `src/pages/CredenciamentoPage.tsx` | A produtora envia razão social, CNPJ e contato e acompanha a situação (Em análise, Aprovada, Suspensa). CNPJ inválido ou repetido aparece em mensagem própria, sem apagar o formulário. Há um link para ela em "Meu perfil" |
| `/admin/organizadores` | `src/pages/admin/OrganizadoresPage.tsx` | O Admin lista as solicitações (padrão: pendentes; filtro por situação; paginação) e aprova ou suspende cada uma. A lista é recarregada depois de cada decisão |

As chamadas ficam em `src/api/organizadores.ts` e passam pelo `authRequest`, que renova a sessão num `401`. As páginas não leem os papéis da sessão: quem não é Admin recebe `403` da API e vê "Acesso negado: esta página é exclusiva de administradores." O papel `ORGANIZADOR` chega no próximo access token depois da aprovação (até 5 minutos, ou ao entrar de novo).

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
