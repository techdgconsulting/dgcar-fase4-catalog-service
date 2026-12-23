package br.com.dgcar.catalog.adapter;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ConnectionFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;

/** Publica no máximo um evento por chamada, confirmando a entrega antes de marcá-lo publicado. */
public final class PublicadorOutboxRabbit {
    private final DataSource dataSource;
    private final ConnectionFactory rabbit;
    private final String exchange;
    private final String routingKey;
    private final long timeoutMs;

    public PublicadorOutboxRabbit(DataSource dataSource, ConnectionFactory rabbit, String exchange, String routingKey, long timeoutMs) {
        this.dataSource = Objects.requireNonNull(dataSource);
        this.rabbit = Objects.requireNonNull(rabbit);
        this.exchange = Objects.requireNonNull(exchange);
        this.routingKey = Objects.requireNonNull(routingKey);
        if (timeoutMs <= 0) throw new IllegalArgumentException("timeout deve ser positivo");
        this.timeoutMs = timeoutMs;
    }

    public boolean publicarUm() throws SQLException, IOException, TimeoutException, InterruptedException {
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                UUID evento;
                String payload;
                String tipo;
                try (var q = conn.prepareStatement("""
                    SELECT evento_id, tipo, jsonb_build_object(
                        'messageId', evento_id, 'type', tipo, 'version', 2,
                        'occurredAt', criado_em, 'correlationId', correlation_id,
                        'causationId', causation_id, 'sagaId', saga_id, 'osId', os_id,
                        'payload', jsonb_build_object('operationId', operacao_id,
                            'reservaId', reserva_id, 'itens', itens,
                            'orcamentoId', (SELECT t.orcamento_id FROM catalog_tentativas_reserva t
                                WHERE t.operacao_id = catalog_outbox.operacao_id OR t.reserva_id = catalog_outbox.reserva_id LIMIT 1),
                            'orcamentoVersao', (SELECT t.orcamento_versao FROM catalog_tentativas_reserva t
                                WHERE t.operacao_id = catalog_outbox.operacao_id OR t.reserva_id = catalog_outbox.reserva_id LIMIT 1)))::text
                    FROM catalog_outbox WHERE publicado_em IS NULL
                    ORDER BY criado_em, evento_id FOR UPDATE SKIP LOCKED LIMIT 1
                    """)) {
                    try (var rs = q.executeQuery()) {
                        if (!rs.next()) { conn.commit(); return false; }
                        evento = rs.getObject(1, UUID.class); tipo = rs.getString(2); payload = rs.getString(3);
                    }
                }
                try (var conexao = rabbit.newConnection(); var canal = conexao.createChannel()) {
                    canal.exchangeDeclare(exchange, "topic", true);
                    canal.confirmSelect();
                    AtomicBoolean devolvida = new AtomicBoolean();
                    canal.addReturnListener((replyCode, replyText, returnedExchange, returnedKey, properties, body) -> devolvida.set(true));
                    AMQP.BasicProperties properties = new AMQP.BasicProperties.Builder()
                            .contentType("application/json").deliveryMode(2).messageId(evento.toString()).type(tipo).build();
                    canal.basicPublish(exchange, routingKey, true, properties, payload.getBytes(StandardCharsets.UTF_8));
                    canal.waitForConfirmsOrDie(timeoutMs);
                    if (devolvida.get()) throw new IOException("Evento devolvido pelo RabbitMQ: rota sem fila vinculada");
                }
                try (var update = conn.prepareStatement("UPDATE catalog_outbox SET publicado_em = CURRENT_TIMESTAMP WHERE evento_id = ?")) {
                    update.setObject(1, evento); update.executeUpdate();
                }
                conn.commit();
                return true;
            } catch (SQLException | IOException | TimeoutException | InterruptedException | RuntimeException ex) {
                try { conn.rollback(); } catch (SQLException rollback) { ex.addSuppressed(rollback); }
                if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
                throw ex;
            }
        }
    }
}
