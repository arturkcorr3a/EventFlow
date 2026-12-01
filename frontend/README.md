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

Rotas: `/` (catálogo), `/eventos/:eventoId`, `/login`, `/auth/callback` (retorno do Keycloak), `/perfil`, `/meus-ingressos`, `/organizador`, `/operador` e `/admin`. Qualquer outro caminho mostra "Página não encontrada".

## Autenticação

O cadastro e o login acontecem nas páginas do Keycloak, e a SPA nunca recebe a senha. Em `/login`, "Entrar" e "Criar conta" redirecionam ao realm `eventflow` pelo fluxo de código de autorização com PKCE (S256), como o cliente público `eventflow-spa`. "Criar conta" acrescenta `prompt=create`, que abre direto o formulário de cadastro. O Keycloak devolve o navegador para `/auth/callback`, onde a SPA troca o código pelos tokens e volta à página em que o login começou.

| Arquivo | Papel |
|---|---|
| `src/auth/config.ts` | `createUserManager()`: cliente OIDC (`oidc-client-ts`) com o realm e o cliente da configuração de build |
| `src/auth/AuthProvider.tsx` | Mantém a sessão; envolve o router em `main.tsx` |
| `src/auth/context.ts` | `useAuth()`: `user` (nome e access token, ou `null`), `login(returnTo)`, `register(returnTo)` e `completeLogin()` |

A sessão fica no `sessionStorage` da aba: sobrevive a recarregar a página e acaba ao fechar a aba ou quando o access token expira. Ainda não há renovação automática nem "Sair" (US-13). Para chamar uma API em nome do usuário, envie o token:

```ts
const { user } = useAuth()
const perfil = await api.request<Perfil>('/api/iam/me', {
  headers: { Authorization: `Bearer ${user.accessToken}` },
})
```

| Variável de build | Padrão | Uso |
|---|---|---|
| `VITE_OIDC_AUTHORITY` | `http://localhost:8180/realms/eventflow` | Realm do Keycloak (emissor OIDC) |
| `VITE_OIDC_CLIENT_ID` | `eventflow-spa` | Cliente público da SPA no realm |

Para testar o login localmente, suba o Keycloak ([`infra/keycloak/README.md`](../infra/keycloak/README.md)) e rode `npm run dev`. Abra http://localhost:5173/login, escolha "Criar conta" e preencha o formulário: a SPA volta autenticada, com o seu nome no cabeçalho. O endereço `http://localhost:5173/*` já está entre os redirecionamentos aceitos pelo realm. A página `/perfil` também precisa do IAM e do gateway em execução.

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
