# Front-end

SPA usada por clientes, organizadores, operadores e administradores, em React com TypeScript (Vite). As telas e o mapa de navegação estão no [Figma](https://www.figma.com/design/l8cGIRQNOdE1IAtMQbvBh2/EventFlow-%C2%B7-Mockups).

## Estrutura

| Caminho | Conteúdo |
|---|---|
| `src/app/routes.tsx` | Rotas da SPA, todas dentro do layout comum |
| `src/app/Layout.tsx` | Cabeçalho com a marca e a navegação, e a página atual |
| `src/pages/` | Páginas; as atuais são provisórias, até a história de cada tela |
| `src/api/client.ts` | Cliente HTTP único para o API Gateway |

Nomes no código: só os termos de domínio ficam em português (`CatalogoPage`, `EventoPage`, `IngressosPage`); o resto do código fica em inglês. Os textos exibidos ao usuário e as URLs ficam em português.

Rotas iniciais: `/` (catálogo), `/eventos/:eventoId`, `/login`, `/meus-ingressos`, `/organizador`, `/operador` e `/admin`. Qualquer outro caminho mostra "Página não encontrada".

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
