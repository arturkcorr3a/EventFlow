# Emissão

Emissão de ingressos e notificações. Consome do Kafka os eventos de pagamento confirmado, gera o ingresso em PDF com carimbo de tempo e QR Code, envia o comprovante e atualiza a tela do cliente em tempo real por WebSocket. O consumo das mensagens é idempotente.
