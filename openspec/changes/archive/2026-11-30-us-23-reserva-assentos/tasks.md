# Tasks

Os grupos correspondem aos itens do checklist `Tasks` do cartão no Trello (US-23.1 a US-23.6), indicados entre parênteses. As decisões citadas (D1 a D8) estão em `design.md`.

## 1. Estratégia de bloqueio (US-23.1)

- [x] 1.1 Registrar no `design.md` a estratégia de bloqueio (D1, D2, D3) e a alternativa do lock no Redis, a decidir pelo teste de carga (US-49)

## 2. Esquema e ajustes no E3

- [x] 2.1 Criar a migração `V6__reserva.sql` (reserva e reserva_item) conforme o modelo de dados §5, sobre as tabelas das US-18 a US-20. Verificar com `BaseServiceIT` (histórico com as versões 1 a 6)
- [x] 2.2 `ClockConfig` com `@ConditionalOnMissingBean` e `SecurityConfig` pública (D7)

## 3. Alocação tudo ou nada (US-23.2, US-23.3 e US-23.4)

- [x] 3.1 Domínio: `SolicitacaoReserva`, `AlocacaoLotes` (sobre o `LoteVigente` da US-20), `Reserva`, `ReservaItem`, `Assento`, `Setor` e `EstadoReserva`, com testes unitários (virada de lote, prazo de 10 minutos, validação do pedido). Verificar com `./mvnw test` e cobertura do `domain` ≥ 70%
- [x] 3.2 Aplicação: `ReservaService.reserve` e `find`, com o `EventoRepository` da US-18, o `CatalogoInvalidador` da US-21 e as portas `AssentoRepository`, `EstoqueLoteRepository` e `ReservaRepository`, travando assentos e lotes na ordem de D2. Teste unitário com Mockito
- [x] 3.3 Persistência: adaptadores JDBC com `FOR UPDATE SKIP LOCKED` nos assentos e `FOR UPDATE` nos lotes, em ordem de `id`, escrita condicional dos assentos e decremento condicional dos lotes
- [x] 3.4 API: `ReservaController` (`POST` e `GET`) com o contrato de D5, mapeamentos no `ApiExceptionHandler` e teste `@WebMvcTest`

## 4. Evento pela outbox (US-23.5)

- [x] 4.1 `ReservaEventPayload` e `reservation.created` gravado com `OutboxRepository.registrar` na transação da reserva (D6)
- [x] 4.2 `RESERVA` → `inventario.reservas` no mapa de tópicos do `KafkaPublicadorMensagens`, com teste unitário

## 5. Testes de integração (US-23.6)

- [x] 5.1 `IntegrationTestSupport` com PostgreSQL, Kafka e JWKS em Testcontainers, tokens assinados e `MutableClock`
- [x] 5.2 `ReservaIT` com os cenários de `reserva-assentos`
- [x] 5.3 `ReservaConcurrencyIT`: 500 requisições simultâneas no mesmo assento e 50 na pista com 5 lugares
- [x] 5.4 `ReservaEventosIT` com os cenários de "Evento de reserva criada" e "Mensagem de reserva publicada"

## 6. Documentação e verificação

- [x] 6.1 Atualizar `services/inventario/README.md` (rotas, como testar), `docs/modelo-dados-conceitual.md` §13 e `docs/estrutura-mensageria-kafka.md` §9
- [x] 6.2 Rodar `./mvnw -B spotless:check checkstyle:check verify` no Inventário, com todos os testes passando

## Registro da verificação

- `./mvnw -B clean spotless:check checkstyle:check verify` no Inventário, sobre o `develop` com as US-18 a US-21: 190 testes unitários e 113 de integração passando (os do E3 continuam verdes). Cobertura de linhas do pacote `domain`: 99,1% (445 de 449).
- A primeira execução do `ReservaConcurrencyIT` com `FOR UPDATE` simples criou uma única reserva, mas 15 das 499 requisições perdedoras responderam `500` por esgotar o `connection-timeout` do Hikari esperando o lock. O travamento dos assentos passou a `SKIP LOCKED` (design D1), e as 499 passaram a responder `409`.
- Com 500 requisições liberadas ao mesmo tempo, algumas ainda esperavam mais que os 5 s do `connection-timeout` do serviço por uma das 10 conexões do pool e respondiam `500`, sem relação com locks. O `IntegrationTestSupport` sobe o serviço com `spring.datasource.hikari.connection-timeout=30000`: os testes verificam a corretude sob concorrência, e a capacidade fica para o teste de carga (US-49).
- A primeira versão desta mudança foi escrita antes da integração do E3 e criava as próprias tabelas de evento, mapa e lotes, a própria outbox e a própria regra de lote vigente. Ela foi refeita sobre o `develop` com as US-18 a US-21, reaproveitando tudo isso (design D4, D6 e D7).
