Descrição da estrutura de mensageria do Kafka

Visão geral
A plataforma EventFlow utilizará o Apache Kafka como mecanismo de mensageria assíncrona, permitindo a comunicação entre os microsserviços responsáveis pelo gerenciamento de eventos, reservas, pagamentos, emissão de ingressos e notificações. A utilização dessa tecnologia tem como objetivo reduzir a dependência de chamadas síncronas entre os serviços, melhorar a escalabilidade da aplicação e garantir maior resiliência durante períodos de alta demanda, especialmente na abertura de vendas de ingressos.
O Kafka atuará como intermediário na comunicação entre os microsserviços. Dessa forma, quando uma operação relevante ocorrer, o serviço responsável publicará uma mensagem em um tópico específico, que poderá ser consumida pelos demais serviços interessados. Essa abordagem permite que diferentes funcionalidades sejam executadas de maneira independente, sem exigir que todos os serviços estejam disponíveis simultaneamente.
A estrutura proposta considera os requisitos estabelecidos no enunciado do projeto, principalmente a prevenção de sobre-venda de ingressos, a expiração de reservas após 10 minutos, o processamento seguro de pagamentos e a emissão assíncrona de ingressos.
A comunicação será organizada em tópicos, responsáveis por armazenar os eventos publicados pelos microsserviços. Cada tópico representará um conjunto de acontecimentos relacionados a uma funcionalidade da plataforma.

A estrutura inicial proposta para o EventFlow contempla os seguintes tópicos:

Tópico	                    Evento	                    Responsabilidade
reservas-criadas	        Reserva criada	            Informar que uma reserva temporária foi realizada.
reservas-expiradas	        Reserva expirada	        Comunicar o vencimento de uma reserva e permitir a liberação dos ingressos.
pagamentos-confirmados	    Pagamento confirmado	    Informar a conclusão de um pagamento e iniciar a emissão dos ingressos.
pagamentos-recusados	    Pagamento recusado	        Comunicar falhas ou recusas no processamento financeiro.
ingressos-emitidos	        Ingresso emitido	        Informar que o ingresso foi gerado e está disponível para o comprador.
notificacoes-pendentes	    Notificação solicitada	    Encaminhar solicitações de envio de comprovantes e notificações aos usuários.

Fluxo de comunicação entre os microsserviços
O fluxo de mensageria terá início quando um usuário realizar uma reserva de ingressos. O serviço de inventário será responsável por verificar a disponibilidade e realizar o bloqueio atômico dos ingressos solicitados, impedindo que diferentes usuários reservem simultaneamente a mesma unidade.
Após a confirmação da reserva, o evento correspondente será publicado no Kafka, permitindo que o serviço de pedidos e checkout dê continuidade ao processamento. A reserva permanecerá válida por 10 minutos. Caso o pagamento não seja concluído nesse intervalo, o sistema deverá identificar sua expiração, liberar os ingressos reservados e publicar o evento correspondente.
Quando o pagamento for confirmado, o serviço de transações publicará um evento no tópico pagamentos-confirmados. Esse evento será consumido pelo serviço de emissão de ingressos, responsável pela geração do documento em PDF, contendo QR Code e carimbo de tempo.
Após a emissão, um novo evento será publicado para informar que o ingresso está disponível. O serviço de notificações poderá consumir esse evento e realizar o envio do comprovante ao comprador. A plataforma também deverá permitir a atualização da interface em tempo real, apresentando ao usuário o andamento de sua compra.

Estrutura das mensagens
As mensagens publicadas no Kafka deverão seguir uma estrutura padronizada, facilitando sua interpretação pelos diferentes microsserviços. Propõe-se a utilização do formato JSON, contendo informações que permitam identificar o evento, sua origem e os dados necessários ao processamento.

Cada mensagem deverá apresentar os seguintes campos:
- eventId: identificador único do evento, utilizado no controle de duplicidade.
- eventType: tipo de evento publicado.
- timestamp: data e horário em que o evento foi gerado.
- source: microsserviço responsável pela publicação.
- payload: informações específicas relacionadas ao evento.

Como exemplo, uma mensagem de confirmação de pagamento poderá apresentar a seguinte estrutura:

{
  "eventId": "evt-001",
  "eventType": "PAGAMENTO_CONFIRMADO",
  "timestamp": "2026-11-04T18:30:00Z",
  "source": "servico-pagamentos",
  "payload": {
    "pedidoId": "ped-123",
    "usuarioId": "usr-456",
    "valor": 250.00,
    "status": "PAGO"
  }
}

Essa padronização permitirá que os consumidores identifiquem os eventos recebidos e executem as operações correspondentes, mantendo uma estrutura consistente de comunicação.

Confiabilidade e tratamento de falhas
Para garantir a confiabilidade da comunicação, a arquitetura deverá considerar mecanismos de prevenção de perda de mensagens, controle de duplicidade e recuperação de falhas.
Um dos principais mecanismos previstos é o padrão Transactional Outbox, aplicado ao serviço de transações. Nesse modelo, as alterações realizadas no banco de dados e o registro do evento a ser publicado ocorrerão dentro de uma mesma transação ACID. Posteriormente, um processo responsável pela leitura da Outbox encaminhará os eventos pendentes ao Kafka.
Essa abordagem evita o problema conhecido como Dual-Write Dilemma, no qual uma operação pode ser persistida no banco de dados sem que o evento correspondente seja publicado, ou vice-versa.
Também será necessário implementar mecanismos de idempotência nos consumidores. Como uma mensagem poderá ser entregue mais de uma vez, cada serviço deverá verificar se determinado evento já foi processado antes de executar novamente uma operação. Esse controle é especialmente importante na emissão de ingressos, evitando que o mesmo pagamento resulte na geração indevida de ingressos duplicados.
O processamento das mensagens deverá considerar ainda estratégias de repetição em caso de falhas temporárias. Para situações em que o processamento não puder ser concluído após as tentativas previstas, propõe-se a utilização de tópicos de mensagens com falha, conhecidos como Dead Letter Topics (DLT), permitindo a análise e o tratamento posterior dos eventos.
A organização dos consumidores em grupos de consumo (consumer groups) também permitirá distribuir o processamento entre diferentes instâncias de um mesmo serviço. Para eventos associados a uma mesma reserva ou pedido, a utilização de uma chave de particionamento consistente contribuirá para preservar sua ordem de processamento dentro de uma partição.

Infraestrutura e monitoramento
O ambiente de desenvolvimento deverá disponibilizar o Apache Kafka por meio de contêineres Docker, integrados aos demais componentes da plataforma utilizando Docker Compose, conforme previsto no enunciado.
A infraestrutura deverá contemplar o broker Kafka, os microsserviços produtores e consumidores e uma interface de gerenciamento de mensageria. Essa interface permitirá visualizar tópicos, partições, mensagens e grupos de consumidores, facilitando a identificação de problemas durante o desenvolvimento e os testes.
Também deverão ser acompanhadas métricas relacionadas ao funcionamento da mensageria, como a quantidade de eventos publicados, o tempo de processamento, as falhas de consumo e o atraso dos consumidores (consumer lag).
Para validar a integração entre os serviços, deverão ser realizados testes utilizando instâncias reais do Kafka por meio do Testcontainers. Esses testes permitirão verificar a publicação e o consumo de eventos, o tratamento de mensagens duplicadas e o comportamento dos serviços diante de falhas de comunicação.

Conclusão
A utilização do Apache Kafka na arquitetura do EventFlow permitirá organizar a comunicação entre os microsserviços de maneira assíncrona, reduzindo o acoplamento entre os componentes e favorecendo a escalabilidade da plataforma.
A combinação de tópicos de domínio, mensagens padronizadas, consumidores idempotentes e do padrão Transactional Outbox contribuirá para a confiabilidade das operações relacionadas a reservas, pagamentos e emissão de ingressos. Dessa forma, a estrutura de mensageria proposta atende aos requisitos arquiteturais do projeto e estabelece uma base para o processamento de eventos em cenários de alta concorrência.