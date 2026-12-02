# Tasks

Os grupos seguem os itens do checklist `Tasks` do cartão no Trello (US-27.1 a US-27.6), indicados entre parênteses; os itens 27.3 e 27.4 foram ajustados conforme "Conflitos" no `design.md`. As decisões citadas (D1 a D11) estão em `design.md`.

## 1. Núcleo da outbox (compartilhado com a US-31)

- [x] 1.1 Gerar `NovaMensagem`, `MensagemOutbox`, `OutboxRepository`, `JdbcOutboxRepository`, `ClockConfig` e `V2__outbox.sql` com o comando da seção 2 do arquivo de decisões do E5, sem edição manual depois; verificar com `./mvnw -q spotless:check compile` e com `diff` contra a fonte do Inventário (só o pacote e o nome do banco mudam)

## 2. Máquina de estados no domínio (US-27.1, US-27.2)

- [x] 2.1 `EstadoPedido`, `MotivoTransicao` (D1), `ItemPedido`, `DadosCliente`, `DadosEvento`, `Pedido` com `criar` e `aplicar`, `TransicaoPedido` e `ResultadoTransicao`, sem Spring; verificar com `PedidoTest` e `EstadoPedidoTest` cobrindo cada transição permitida, cada transição rejeitada (inclusive a partir dos finais e a recusa fora do prazo) e as validações dos records

## 3. Persistência (US-27.5)

- [x] 3.1 `V3__pedido.sql` com `pedido`, `item_pedido` e `historico_pedido` (D7); verificar pelo Flyway no `PedidoIT`
- [x] 3.2 Porta `PedidoRepository` e `JdbcPedidoRepository` (inserir com itens, buscar, travar `FOR UPDATE`, atualizar estado com `versao`, gravar e listar histórico, traduzir a violação de `reserva_id` em `PedidoJaExisteException`); verificar pelo `PedidoIT`

## 4. Caso de uso e eventos (US-27.1, US-27.5)

- [x] 4.1 `PedidoEventPayload` com `order.status-changed` (§5.3) e `order.paid` (§5.4) e agregado `PEDIDO` (D5); verificar com `PedidoEventPayloadTest`
- [x] 4.2 `PedidoService.transicionar` com trava, histórico, log de aviso na rejeição e outbox só na aceita (D2, D6); verificar com `PedidoServiceTest`
- [x] 4.3 Porta `Inventario` e `PedidoService.criar` com consulta fora da transação, checagens de duplicado e de reserva ativa e transição `RESERVA_CONFIRMADA` (D3, D4); verificar com `PedidoServiceTest`

## 5. Cliente do Inventário e API (US-27.3)

- [x] 5.1 Adaptador `inventario.HttpInventario` com `RestClient`, repasse do token e mapeamento de erros (D8), `eventflow.inventario.url` no fim do `application.yaml` (D9) e regra do pacote no `ArchitectureTest`; verificar com `HttpInventarioTest` e `ArchitectureTest`
- [x] 5.2 `PedidoController` (`POST` e `GET /api/checkout/pedidos`), `Tokens`, `ErroResponse` e `ApiExceptionHandler` (D10); verificar pelo `PedidoIT`
- [x] 5.3 `PedidoIT` com PostgreSQL em Testcontainers, JWKS e Inventário falsos: criação, cópias, recusas `400`/`401`/`403`/`404`/`409`/`503`, consulta pelo dono e por outro usuário, ciclo completo com recusa e aprovação, `order.paid`, expiração, rejeição registrada sem outbox e transições concorrentes

## 6. Documentação (US-27.6)

- [x] 6.1 Diagrama de estados (Mermaid) e regras de transição na seção 6 de `docs/modelo-dados-conceitual.md`, e linhas das entidades do Checkout na tabela de estado atual
- [x] 6.2 Seção "Pedido" logo após o parágrafo inicial de `services/checkout/README.md` (rotas, exemplo de chamada, estados, eventos) e `INVENTARIO_URL` como lida pelo código na tabela de configuração

## 7. Verificação

- [x] 7.1 `./mvnw -B clean verify` em `services/checkout` (Spotless, Checkstyle, unitários, ITs e JaCoCo ≥ 70% no `domain`) e `openspec validate us-27-pedido-maquina-estados --strict` passando

## Workflow follow-up

- Arquivar a mudança com `opsx:archive` na própria branch, como último commit antes do PR.
- Antes do push, conferir se a US-31 entrou na `develop` e, se sim, fazer rebase.

## Registro da verificação

- `./mvnw -B clean verify` no Checkout: 76 testes unitários e 7 de arquitetura, 34 de integração (`PedidoIT` 19, `AuthorizationIT` 8, `BaseServiceIT` 7) e `RequiredEnvironmentVariablesTest` passando; Spotless e Checkstyle sem violações. Cobertura de linhas do pacote `domain`: 100% (83 de 83).
- `BaseServiceIT`: a lista esperada do histórico do Flyway passou a `"1:true", "2:true", "3:true"` (conflito 5 do `design.md`), com autorização explícita do usuário.
- `openspec validate us-27-pedido-maquina-estados --strict` passando.
