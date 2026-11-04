# Serviços

Um diretório por microsserviço, cada um com um projeto Java com Spring Boot independente (build, testes e Dockerfile próprios), conforme [`docs/pipeline-desenvolvimento.md`](../docs/pipeline-desenvolvimento.md).

| Diretório | Módulo do enunciado |
|---|---|
| [`iam/`](iam/) | IAM: identidade, autenticação e autorização |
| [`inventario/`](inventario/) | Catálogo, assentos e bloqueio |
| [`checkout/`](checkout/) | Pedidos, checkout e transações |
| [`emissao/`](emissao/) | Emissão de ingressos, PDF e notificações |
| [`telemetria/`](telemetria/) | Telemetria e métricas |

Os projetos são criados na história US-11 (esqueleto dos serviços, gateway e SPA).
