# ambiente-local Specification

## Purpose

Define o ambiente completo de desenvolvimento e demonstração do EventFlow, que sobe com um único comando do Docker Compose: quais componentes existem, como ficam saudáveis e em que ordem, e o que é preparado automaticamente na subida.

## Requirements

### Requirement: Subida do ambiente completo
O ambiente DEVE (MUST) subir, com um único comando do Docker Compose a partir da raiz do repositório e de um arquivo `.env` copiado do exemplo, o PostgreSQL, o Redis, o Kafka, a UI de mensageria, o simulador de SMTP, o Keycloak, os serviços `iam`, `inventario`, `checkout`, `emissao` e `telemetria`, o simulador de gateway de pagamento, o API Gateway e a SPA.

#### Scenario: Subida a partir de um clone limpo
- **QUANDO** o desenvolvedor copia `.env.example` para `.env` e executa `docker compose up -d --wait` numa máquina sem volumes do projeto
- **ENTÃO** o comando termina com sucesso
- **E** todos os contêineres de longa duração estão em execução e saudáveis
- **E** os contêineres de inicialização terminaram com código de saída 0

#### Scenario: Componentes acessíveis pelo host
- **QUANDO** o ambiente está de pé
- **ENTÃO** a SPA, o API Gateway, a UI de mensageria, o simulador de SMTP, o simulador de pagamento e o console do Keycloak respondem nas portas do host documentadas no README

### Requirement: Healthcheck dos contêineres
Todo contêiner de longa duração DEVE (MUST) declarar um healthcheck que só é considerado saudável quando o componente está pronto para atender. Para os serviços e o gateway, o healthcheck DEVE consultar `/actuator/health`. Contêineres de inicialização, que executam uma tarefa e terminam, são verificados pelo código de saída.

#### Scenario: Serviço com banco operante
- **QUANDO** um serviço de domínio está em execução e seu banco responde
- **ENTÃO** o estado de saúde do contêiner é `healthy`

#### Scenario: Serviço com banco inacessível
- **QUANDO** o PostgreSQL é parado com o ambiente de pé
- **ENTÃO** os contêineres dos serviços de domínio passam ao estado `unhealthy` após esgotadas as tentativas do healthcheck

### Requirement: Ordem de dependências
Cada contêiner DEVE (MUST) iniciar somente depois que suas dependências estiverem saudáveis ou, no caso de contêineres de inicialização, concluídas com sucesso. As dependências de cada serviço DEVEM ser as previstas na arquitetura C4, mesmo que o código atual ainda não as use: banco, Redis, tópicos do Kafka, Keycloak e simulador de SMTP, conforme o serviço. O gateway DEVE depender de todos os serviços, e a SPA, do gateway.

#### Scenario: Serviço aguarda o banco
- **QUANDO** o ambiente sobe e o PostgreSQL ainda não está saudável
- **ENTÃO** nenhum serviço de domínio é iniciado até o PostgreSQL ficar saudável

#### Scenario: Serviço aguarda os tópicos
- **QUANDO** o ambiente sobe
- **ENTÃO** `inventario`, `checkout`, `emissao` e `telemetria` só iniciam depois que o contêiner de criação dos tópicos terminou com sucesso

#### Scenario: Dependências declaradas conforme a arquitetura
- **QUANDO** a configuração do Compose é inspecionada (`docker compose config`)
- **ENTÃO** `iam` depende do PostgreSQL, do Redis e do Keycloak
- **E** `inventario` depende do PostgreSQL, do Redis, dos tópicos do Kafka e do Keycloak
- **E** `checkout` e `telemetria` dependem do PostgreSQL, dos tópicos do Kafka e do Keycloak
- **E** `emissao` depende do PostgreSQL, dos tópicos do Kafka, do Keycloak e do simulador de SMTP
- **E** o gateway depende dos cinco serviços e do Keycloak, e a SPA depende do gateway

### Requirement: Bancos isolados por serviço
O PostgreSQL DEVE (MUST) ser criado na primeira subida com um banco e um usuário exclusivos para cada serviço (`<servico>_db`, usuário `<servico>`) e um banco exclusivo para o Keycloak. O usuário de um serviço NÃO DEVE conseguir conectar no banco de outro serviço.

#### Scenario: Serviço conecta no próprio banco
- **QUANDO** o ambiente está de pé
- **ENTÃO** cada serviço de domínio está conectado ao seu `<servico>_db` com o usuário `<servico>` e aplicou a migração base

#### Scenario: Acesso ao banco de outro serviço negado
- **QUANDO** o usuário `iam` tenta conectar no banco `inventario_db`
- **ENTÃO** a conexão é recusada por falta de permissão

### Requirement: Criação automática dos tópicos
Na subida, o ambiente DEVE (MUST) criar os tópicos de domínio e de navegação definidos em `docs/estrutura-mensageria-kafka.md` e seus tópicos `.DLT`, com o número de partições e a retenção daquele documento. A criação DEVE ser idempotente, e o broker NÃO DEVE criar tópicos automaticamente ao receber uma mensagem para um tópico inexistente.

#### Scenario: Tópicos criados na primeira subida
- **QUANDO** o ambiente sobe pela primeira vez
- **ENTÃO** existem `inventario.eventos`, `inventario.reservas`, `checkout.pedidos`, `emissao.ingressos` e `telemetria.navegacao`, cada um com seu `.DLT`
- **E** cada tópico tem o número de partições e o `retention.ms` definidos no documento de mensageria

#### Scenario: Nova subida com tópicos existentes
- **QUANDO** o ambiente é derrubado sem apagar os volumes e sobe de novo
- **ENTÃO** o contêiner de criação dos tópicos termina com sucesso sem alterar os tópicos existentes

#### Scenario: Tópico inexistente não é criado sob demanda
- **QUANDO** um produtor publica num tópico que não está no documento de mensageria
- **ENTÃO** a publicação falha e o tópico não é criado

### Requirement: Importação automática do realm
Na subida, o Keycloak DEVE (MUST) importar o realm `eventflow` com os papéis de realm `CLIENTE`, `ORGANIZADOR`, `OPERADOR` e `ADMIN`, o cliente público da SPA e o cliente confidencial do IAM. Um novo usuário DEVE receber o papel `CLIENTE` por padrão. Se o realm já existir, a importação NÃO DEVE sobrescrevê-lo.

#### Scenario: Realm disponível após a subida
- **QUANDO** o ambiente está de pé
- **ENTÃO** `GET /realms/eventflow/.well-known/openid-configuration` no Keycloak responde `200`
- **E** o realm tem os papéis `CLIENTE`, `ORGANIZADOR`, `OPERADOR` e `ADMIN` e os clientes da SPA e do IAM

#### Scenario: Papel padrão de um novo usuário
- **QUANDO** um usuário é criado no realm `eventflow` sem papéis explícitos
- **ENTÃO** o usuário tem o papel `CLIENTE`

#### Scenario: Reinício preserva o realm
- **QUANDO** um usuário é criado no realm e o ambiente é derrubado sem apagar os volumes e sobe de novo
- **ENTÃO** o usuário continua existindo

#### Scenario: Cliente do IAM obtém token
- **QUANDO** o cliente do IAM solicita um token com o fluxo de credenciais do cliente, usando o segredo definido no `.env`
- **ENTÃO** o Keycloak emite um token de acesso

### Requirement: Configuração por arquivo de ambiente
O ambiente DEVE (MUST) ler senhas, segredos e portas de um arquivo `.env` não versionado, com um `.env.example` versionado contendo todas as variáveis e valores fictícios. Se uma variável obrigatória estiver ausente, o Compose DEVE recusar a subida indicando o nome da variável.

#### Scenario: Variável obrigatória ausente
- **QUANDO** o desenvolvedor executa `docker compose up` sem a variável `POSTGRES_PASSWORD` no `.env`
- **ENTÃO** o Compose não inicia nenhum contêiner
- **E** a mensagem de erro cita `POSTGRES_PASSWORD`

#### Scenario: Exemplo completo
- **QUANDO** o `.env.example` é copiado para `.env` sem alterações
- **ENTÃO** o ambiente sobe com sucesso

### Requirement: Persistência entre subidas
Os dados do PostgreSQL, do Kafka, do Redis e os PDFs de ingressos DEVEM (MUST) ficar em volumes nomeados, preservados quando o ambiente é derrubado sem a opção de remover volumes e apagados com ela.

#### Scenario: Dados preservados
- **QUANDO** o ambiente é derrubado com `docker compose down` e sobe de novo
- **ENTÃO** o histórico de migrações dos bancos e as mensagens dos tópicos continuam presentes

#### Scenario: Ambiente zerado
- **QUANDO** o ambiente é derrubado com `docker compose down -v` e sobe de novo
- **ENTÃO** os bancos, usuários, tópicos e o realm são recriados do zero

### Requirement: Ferramentas de apoio
O ambiente DEVE (MUST) oferecer uma UI de mensageria conectada ao Kafka, que lista os tópicos e grupos de consumo, e um simulador de SMTP que recebe os e-mails enviados pelos serviços e os exibe numa interface web, sem entregá-los a destinatários reais.

#### Scenario: Tópicos visíveis na UI de mensageria
- **QUANDO** o desenvolvedor abre a UI de mensageria com o ambiente de pé
- **ENTÃO** o cluster aparece conectado e lista os tópicos criados na subida

#### Scenario: E-mail capturado pelo simulador
- **QUANDO** um e-mail é enviado ao simulador de SMTP pela rede do Compose
- **ENTÃO** a mensagem aparece na interface web do simulador

### Requirement: SPA integrada ao gateway
A SPA servida pelo Compose DEVE (MUST) chamar o API Gateway pela URL do host, e o gateway DEVE aceitar a origem da SPA no Compose e a do servidor de desenvolvimento do Vite.

#### Scenario: Preflight da SPA no Compose
- **QUANDO** um navegador na origem da SPA do Compose envia uma requisição de preflight ao gateway
- **ENTÃO** o gateway responde com `Access-Control-Allow-Origin` igual a essa origem

#### Scenario: Rota da SPA servida pelo Nginx
- **QUANDO** o navegador abre diretamente uma rota da SPA, como `/meus-ingressos`, na porta da SPA no host
- **ENTÃO** o Nginx responde `200` com a página da aplicação

### Requirement: Simulador de pagamento independente na subida
O simulador de gateway de pagamento DEVE (MUST) subir sem dependências de subida, e nenhum contêiner DEVE depender dele para subir: o Checkout o chama pela rede interna e precisa tolerar que ele esteja fora. O healthcheck do simulador DEVE consultar `/actuator/health`, como os serviços.

#### Scenario: Simulador de pagamento sem dependências
- **QUANDO** a configuração do Compose é inspecionada (`docker compose config`)
- **ENTÃO** `simulador-pagamento` não declara dependências
- **E** nenhum contêiner declara dependência de `simulador-pagamento`

#### Scenario: Simulador de pagamento saudável
- **QUANDO** o ambiente está de pé
- **ENTÃO** o contêiner `simulador-pagamento` está `healthy`
- **E** `/actuator/health` responde `UP` na porta 8086 do host

### Requirement: Dados de teste
O repositório DEVE (MUST) oferecer um script que popula o ambiente de pé só pelas APIs públicas (Admin API do Keycloak, IAM e Inventário pelo API Gateway), sem escrever nos bancos. O script DEVE criar usuários de todos os papéis da plataforma com uma senha conhecida e eventos publicados com imagem, mapa e lotes vigentes. Ele DEVE poder rodar de novo sem duplicar dados.

#### Scenario: Ambiente populado depois da subida
- **QUANDO** o desenvolvedor executa `scripts/seed.sh` com o ambiente de pé e o realm sem usuários
- **ENTÃO** o script termina com sucesso
- **E** existem usuários com os papéis `ADMIN`, `OPERADOR`, `ORGANIZADOR` e `CLIENTE`, que entram com a senha impressa pelo script
- **E** existe um credenciamento de organizador `PENDENTE` para o Admin aprovar
- **E** o catálogo público lista eventos publicados com setores e lote vigente

#### Scenario: Seed executado de novo
- **QUANDO** `scripts/seed.sh` é executado uma segunda vez
- **ENTÃO** o script termina com sucesso
- **E** nenhum usuário, credenciamento ou evento é duplicado

#### Scenario: Ambiente fora do ar
- **QUANDO** o script é executado sem o ambiente de pé
- **ENTÃO** ele termina com código diferente de zero e diz qual endereço não respondeu

### Requirement: Compra de teste
O repositório DEVE (MUST) oferecer um script que faz uma compra pelos mesmos caminhos que a SPA vai usar: reserva de lugares de pista no Inventário, pedido com `Idempotency-Key` e pagamento no Checkout com um cartão de teste do simulador. O script DEVE esperar o resultado do webhook e imprimir os identificadores criados, e DEVE poder parar depois da reserva ou do pedido.

#### Scenario: Compra aprovada
- **QUANDO** `scripts/compra-teste.sh` é executado depois do seed, sem opções
- **ENTÃO** o pedido termina `PAGO`
- **E** a reserva no Inventário termina `CONFIRMADA`

#### Scenario: Parar na reserva
- **QUANDO** o script é executado com `--ate reserva`
- **ENTÃO** ele cria só a reserva `ATIVA` e imprime o endereço dela na SPA

### Requirement: Dados de teste verificados no CI
O smoke test do CI DEVE (MUST) executar o seed duas vezes e uma compra de teste completa, depois da verificação do ambiente, para que uma mudança de contrato que quebre os scripts reprove o PR.

#### Scenario: Contrato alterado sem atualizar o seed
- **QUANDO** um PR muda uma rota ou um corpo usado pelos scripts sem atualizá-los
- **ENTÃO** o estágio de smoke test falha
