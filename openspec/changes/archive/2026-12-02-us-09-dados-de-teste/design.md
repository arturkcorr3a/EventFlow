# Design

## Context

O ambiente local sobe pelo `docker-compose.yml` e é conferido por `scripts/check-environment.sh`. O realm `eventflow` é importado sem usuários. A SPA tem as telas de catálogo, evento, perfil, credenciamento, área do Organizador (eventos, mapa, lotes, painel) e de Admin, e mostra uma reserva em `/reservas/:id`, mas ainda não cria reserva, pedido nem pagamento. O cliente `eventflow-iam` aceita usuário e senha (`grant_type=password`), o que os READMEs já usam para testes pelo terminal.

## Goals / Non-Goals

**Goals:** testar a plataforma com um comando depois da subida; exercitar as mesmas regras, outbox e eventos de um usuário real; quebrar o CI, e não o ambiente de quem testa, quando uma API mudar.

**Non-Goals:** dados de volume (carga é a US-49); dados no ambiente de CI além do smoke test; substituir os testes de integração dos serviços.

## Decisions

### D1 · Pelas APIs, não pelo banco
O seed chama a Admin API do Keycloak e as rotas do IAM e do Inventário pelo API Gateway, com tokens dos próprios usuários. Assim os dados passam pela validação de domínio, pela outbox e pelo Kafka (`event.published` chega à Telemetria, `reservation.*` e `order.*` aos consumidores), e o script falha quando um contrato muda.
- *Alternativa descartada:* migração Flyway de dados ou SQL no `postgres`. Rápido, mas pula regras e outbox, precisa de dados coerentes em cinco bancos e no Keycloak, e entraria em produção junto com as migrações.

### D2 · Script separado, rodado depois da subida, e não um contêiner do Compose
`scripts/seed.sh` roda no host, como o `check-environment.sh`. Um contêiner de seed no Compose atrasaria o `up --wait` de todo mundo, rodaria em toda subida e misturaria dados de teste com a demonstração em ambiente limpo.

### D3 · O primeiro Admin vem do Keycloak; o resto, dos fluxos da plataforma
Ninguém pode dar o papel `ADMIN` pelo IAM antes de existir um Admin, então o seed o atribui pela Admin API do Keycloak (credenciais `KEYCLOAK_ADMIN_*` do `.env`). Depois disso usa os fluxos reais: o Admin dá `OPERADOR` pelo IAM, e o Organizador pede o credenciamento e é aprovado pelo Admin, o que atribui `ORGANIZADOR`. O perfil de cada usuário no IAM é aberto com `GET /api/iam/me`.

### D4 · Pode rodar de novo
Usuários são procurados pelo e-mail e, se existem, só têm a senha redefinida para `SEED_SENHA`. O credenciamento existente é mantido, e só o pendente do Organizador principal é aprovado. Eventos são procurados pelo nome entre os do Organizador, e o existente é pulado inteiro. Um evento criado pela metade (o script parou no meio) fica como está e deve ser apagado à mão ou com `docker compose down -v`.

### D5 · Datas relativas à execução
`eventos.json` traz dias relativos (`diasAteEvento`, `diasAteAberturaVendas`, `diasInicio`, `diasFim`), convertidos pelo `jq` a partir de um único instante, para que os períodos contíguos dos lotes coincidam. A data do evento é às 23:00 UTC (20h em Brasília). Assim o seed vale em qualquer dia: os eventos ficam no futuro e os lotes, vigentes.

### D6 · Senha única e e-mails reservados
Todos os usuários usam `Eventflow@2026` (ou `SEED_SENHA`) e e-mails `@example.com` (domínio reservado, RFC 2606). Os dados são só para o ambiente local; nada disso vai ao `.env` nem ao realm importado.

### D7 · Compra só em setor de pista
`POST /api/inventario/reservas` pede ids de assento para setores numerados, e nenhuma rota pública os lista: o mapa com ids é só do Organizador dono (a US-22 traz o mapa ao vivo). O `compra-teste.sh` compra lugares de pista do primeiro setor disponível, ou do setor pedido.

### D8 · Verificado no smoke test do CI
O estágio 6 roda `scripts/seed.sh` duas vezes (a segunda prova a D4) e `scripts/compra-teste.sh` até o pagamento aprovado e a reserva `CONFIRMADA`. Os scripts entram no filtro `environment`, para que uma mudança só neles também rode o smoke test.

## Risks / Trade-offs

- **O seed depende de vários contratos:** uma mudança de rota ou de corpo quebra o seed. Mitigação: a D8 detecta no PR que fez a mudança.
- **Senha conhecida:** aceitável no ambiente local. O realm do repositório continua sem usuários.
- **Tempo do smoke test:** cerca de 20 chamadas HTTP e a espera do webhook, alguns segundos.
