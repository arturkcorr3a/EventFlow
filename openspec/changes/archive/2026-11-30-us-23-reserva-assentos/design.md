# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/reserva-assentos` e no delta de `specs/outbox-inventario`.

Estado atual que molda a abordagem:

- **US-18:** tabela `evento` (`V2`) e agregado `Evento` com `EstadoEvento`, `EventoRepository.buscar`, `ApiExceptionHandler` com o corpo de erro `ErroResponse` (`codigo`, `mensagem`), `SecurityConfig` com JWT e papéis do realm, `ClockConfig` (que também liga o agendamento) e a outbox: tabela `outbox` (`V3`), `OutboxRepository.registrar(NovaMensagem, agora)`, `OutboxRelayService`, o worker `OutboxRelay` e o `KafkaPublicadorMensagens`, que só conhecia o agregado `EVENTO`.
- **US-19:** tabelas `setor`, `fila` e `assento` (`V4`), com `assento.estado` (`LIVRE`, `RESERVADO`, `VENDIDO`) e `assento.versao` deixados para as reservas, e as portas `MapaRepository`/`MapaService` da edição do mapa, que travam o evento e os assentos antes de alterar.
- **US-20:** tabela `lote` (`V5`) com `quantidade_disponivel` deixada para as reservas, o record `Lote`, a regra `LoteVigente` (lotes por início de venda; um lote esgotado libera o seguinte mesmo antes do início dele) e a porta `LoteRepository` do cadastro de lotes.
- **US-21:** catálogo com cache no Redis e a porta `CatalogoInvalidador`, cujo comentário pede que as histórias de reserva a chamem quando a disponibilidade muda.
- **`services/inventario`:** `spring-boot-starter-jdbc` e Flyway (**sem JPA**), `JdbcClient` com SQL explícito e `ArchitectureTest` com as regras de camadas.
- **Docker Compose (US-09):** o `kafka-init` já cria `inventario.reservas` com 6 partições.

## Goals / Non-Goals

**Goals:**

- Cobrir os quatro critérios da US-23 com testes automatizados, inclusive o de 500 requisições simultâneas, com PostgreSQL e Kafka reais (Testcontainers).
- Reaproveitar as tabelas, a regra de lote vigente, a outbox e o relay do E3 sem duplicá-los.
- Deixar prontos para as US-24 e US-25 as tabelas e o contrato da reserva.

**Non-Goals:**

- Mapa ao vivo por WebSocket (US-22).
- Expiração (US-24), cancelamento (US-25) e confirmação por `order.paid` (US-32).
- Regras por papel na reserva (US-14): qualquer usuário autenticado pode reservar.

## Decisions

### D1. Bloqueio no PostgreSQL, sem lock no Redis

O cartão sugere lock no Redis com `SET NX` e confirmação no PostgreSQL. A mudança usa só o PostgreSQL:

1. `SELECT … FROM assento WHERE id IN (:ids) ORDER BY id FOR UPDATE SKIP LOCKED` trava as linhas dos assentos pedidos que nenhuma outra transação está segurando.
2. Um assento que não voltou na consulta (travado agora por uma reserva concorrente) ou que não está `LIVRE` entra em `assentosEmConflito`; havendo algum, a transação termina sem escrever nada e a resposta é `409`.
3. Senão, `UPDATE assento SET estado = 'RESERVADO', versao = versao + 1 WHERE id IN (:ids) AND estado = 'LIVRE'` (escrita condicional; o número de linhas alteradas é conferido).

**Por que `SKIP LOCKED` e não `FOR UPDATE` simples.** A primeira versão esperava o lock. A corretude se mantinha (uma reserva só), mas no teste de 500 requisições as perdedoras ficavam na fila do lock segurando conexões, e 15 delas estouraram o `connection-timeout` do Hikari (5 s) e responderam `500`. Com `SKIP LOCKED`, quem disputa um assento já travado perde na hora com `409`, sem esperar. É o comportamento desejado no *flash crowd*: a resposta rápida libera a conexão e o cliente escolhe outro lugar.

O custo é um `409` "falso" quando a transação que segurava o assento acaba desfeita (por exemplo, porque outro assento do mesmo pedido estava ocupado): naquele instante o assento estava em disputa, e uma nova tentativa o encontra livre.

O modelo de dados (§5) define o PostgreSQL como garantia final, e um lock no Redis só reduziria a disputa no banco, ao custo de mais uma dependência, de TTL a calibrar e de um caminho de falha a mais (lock órfão). Com `SKIP LOCKED`, as perdedoras já não esperam no banco. A decisão é medir antes: se o teste de carga (US-49) mostrar contenção, o lock no Redis entra como otimização, sem mudar o contrato.

*Alternativa descartada:* versão otimista (`WHERE versao = :lida`) com nova tentativa. Sob disputa forte, quase todas as transações falham e repetem a leitura, sem ganho sobre o `SKIP LOCKED`.

### D2. Ordem fixa dos locks

Toda transação de reserva trava primeiro os assentos, em ordem crescente de `id`, e depois os lotes, também em ordem de `id`. As US-24 e US-25 seguem a mesma ordem ao devolver os lugares. Como duas transações nunca travam as mesmas linhas em ordem inversa, não há deadlock. Na reserva, os assentos nem chegam a esperar (`SKIP LOCKED`, D1); a espera só acontece nos lotes, cuja trava dura o restante de uma transação curta.

### D3. Contador atômico da pista e do lote

`lote.quantidade_disponivel` tem `CHECK (quantidade_disponivel >= 0)` e é decrementada com `UPDATE lote SET quantidade_disponivel = quantidade_disponivel - :n WHERE id = :id AND quantidade_disponivel >= :n`. Como o lote já está travado (D2), o `WHERE` é uma segunda barreira, e a restrição do banco, a terceira.

Em setor numerado o assento é o limite físico, mas o lote também é decrementado: é o que faz o lote esgotar e o próximo entrar em venda (US-20).

### D4. Lote vigente e virada de lote

A regra de qual lote está à venda é a da US-20 (`LoteVigente`), e a reserva não a duplica. `AlocacaoLotes` (domínio, Java puro) atribui os lugares do setor ao lote vigente e, quando ele esgota no meio da reserva, simula o esgotamento e pergunta de novo ao `LoteVigente`, que libera o lote seguinte. Cada `reserva_item` guarda o `lote_id` e o `preco_unitario` do lote que o atendeu. Se não houver lote vigente para todos os lugares, o setor entra em `setoresSemDisponibilidade` do `409`.

O evento está à venda quando está `PUBLICADO` e `abertura_vendas_em` já passou. A regra usa o `Evento` da US-18, lido por `EventoRepository.buscar`.

### D5. Contrato da rota

`POST /api/inventario/reservas`:

```json
{
  "eventoId": "…",
  "assentoIds": ["…", "…"],
  "pista": [{ "setorId": "…", "quantidade": 2 }]
}
```

Os erros seguem o corpo `ErroResponse` da US-18 (`codigo` estável para a SPA e `mensagem` para o usuário):

| Situação | Resposta |
|---|---|
| Reserva criada | `201` com a reserva e `Location: /api/inventario/reservas/{id}` |
| Sem lugares, quantidade menor que 1, assento ou setor repetido | `400` `RESERVA_INVALIDA` |
| Evento inexistente | `404` `EVENTO_NAO_ENCONTRADO` (a exceção da US-18) |
| Evento não `PUBLICADO` ou vendas ainda não abertas; assento de outro evento; setor de pista de outro evento ou numerado | `422` `RESERVA_RECUSADA` |
| Algum assento não `LIVRE` ou setor sem lote que cubra a quantidade | `409` `LUGARES_INDISPONIVEIS`, com `assentosEmConflito` e `setoresSemDisponibilidade` |
| Sem token ou token inválido | `401` |

A reserva devolvida (também por `GET /api/inventario/reservas/{id}`) tem `id`, `eventoId`, `estado`, `criadaEm`, `expiraEm`, `encerradaEm`, `valorTotal` e `itens[]` com `setorId`, `loteId`, `assentoId` (nulo em pista) e `precoUnitario`. O `GET` responde `403` `RESERVA_DE_OUTRO_USUARIO` a quem não é o dono e `404` `RESERVA_NAO_ENCONTRADA` a uma reserva inexistente.

O cliente da reserva é o `sub` do JWT. Como no IAM, um `sub` que não é UUID responde `401`.

### D6. `reservation.created` pela outbox da US-18

O caso de uso chama `OutboxRepository.registrar(new NovaMensagem("RESERVA", reservaId, "reservation.created", payload), agora)` na mesma transação da reserva. O `payload` segue a [estrutura de mensageria](../../../../docs/estrutura-mensageria-kafka.md) §5.2 (`reservaId`, `eventoId`, `clienteId`, `estado`, `criadaEm`, `expiraEm`, `encerradaEm` e `itens[]`), montado por `ReservaEventPayload`, que as US-24 e US-25 reaproveitam para `reservation.expired` e `reservation.cancelled`.

O relay e o publicador da US-18 não mudam, exceto o mapa de tópicos do `KafkaPublicadorMensagens`, que ganha `RESERVA` → `inventario.reservas` (decisão 1 da estrutura de mensageria: um tópico por agregado).

### D7. Convivência com o código do E3

- **Portas próprias da reserva.** O travamento dos assentos e o estoque dos lotes ficam em `AssentoRepository` e `EstoqueLoteRepository` (adaptadores `JdbcAssentoRepository` e `JdbcEstoqueLoteRepository`), separados das portas de edição do mapa e de cadastro de lotes das US-19 e US-20. As tabelas e o record `Lote` são os mesmos; só as operações diferem, e cada caso de uso depende só do que usa.
- **Ordem de locks com a edição do mapa.** A edição do mapa (US-19) trava o evento e depois os assentos, esperando. A reserva nunca trava o evento e não espera pelos assentos (`SKIP LOCKED`), então as duas não formam ciclo.
- **Cache do catálogo.** A reserva chama `CatalogoInvalidador.invalidar()`, que tem efeito depois do commit e é desfeito por um rollback (US-21). A invalidação é O(1) (troca de versão das chaves), então pode ocorrer a cada reserva.
- `ClockConfig.clock()` ganha `@ConditionalOnMissingBean`, para que os testes de integração registrem um relógio controlável (`MutableClock`) antes da subida. Sem isso, a definição do bean substituiria o relógio dos testes. Em produção nada muda.
- `SecurityConfig` passa a ser pública, para que o `@WebMvcTest` do controlador da reserva a importe e teste as respostas `401` com a configuração real.
- `ApiExceptionHandler` ganha os mapeamentos da tabela de D5.

### D8. Estratégia de testes por cenário

| Cenários | Teste |
|---|---|
| Alocação de lotes, vigência, virada, criação da reserva e validação do pedido | Unitários no `domain` (`AlocacaoLotesTest`, `ReservaTest`, `SolicitacaoReservaTest`) |
| Orquestração do caso de uso e mapeamento de erros | `ReservaServiceTest` (Mockito) e `ReservaControllerTest` (`@WebMvcTest` com `jwt()`) |
| Tudo ou nada, `409` com conflitos, pista, lote, `422`, `401`, consulta pelo dono | `ReservaIT`: serviço inteiro com PostgreSQL e Kafka em Testcontainers e JWKS de teste |
| 500 requisições simultâneas no mesmo assento; pista disputada | `ReservaConcurrencyIT` |
| `reservation.created` gravado e publicado com envelope, chave e prazo | `ReservaEventosIT`, que lê o tópico com um consumidor Kafka |

Os testes de integração compartilham uma classe base (`IntegrationTestSupport`) que sobe uma vez por execução o PostgreSQL, o Kafka e o JWKS, assina tokens e registra um relógio controlável (`MutableClock`), que a US-24 usa para simular os 10 minutos.

## Risks / Trade-offs

- **Contenção na abertura de vendas:** as disputas por assento terminam na hora (`SKIP LOCKED`), mas reservas de um mesmo setor ainda se enfileiram na trava do lote vigente. Cada transação é curta, e o pool do Hikari limita as conexões; o teste de carga (US-49) decide se o lock no Redis (D1) é necessário.
- **`409` durante a disputa:** um assento travado por uma reserva que acaba desfeita aparece como conflito para quem chegou ao mesmo tempo (D1).
- **Cache do catálogo sob carga:** cada reserva invalida o catálogo inteiro. Na abertura de vendas isso faz o catálogo ser relido do banco com frequência; se o teste de carga (US-49) mostrar impacto, a invalidação pode passar a ser só do detalhe do evento.
