package br.com.dgcar.catalog.adapter;

import com.rabbitmq.client.Channel;
import java.io.IOException;

/** Contrato inicial de publicação; filas e vínculos pertencem aos consumidores. */
public final class TopologiaCatalog {
    public static final String EXCHANGE = "dgcar.eventos.v1";
    public static final String ROUTING_KEY = "catalog.estoque.v2";
    public static final String COMANDOS_EXCHANGE = "dgcar.comandos.v1";
    public static final String RESERVA_ROUTING_KEY = "catalog.reserva.solicitar.v2";
    public static final String RESERVA_FILA = "catalog.reserva.comandos.v2";
    public static final String RESERVA_FALHAS_FILA = "catalog.reserva.falhas.v2";
    public static final String MOVIMENTO_FILA = "catalog.movimentos.comandos.v2";
    public static final String MOVIMENTO_FALHAS_FILA = "catalog.movimentos.falhas.v2";
    public static final String USO_ROUTING_KEY = "catalog.reserva.usar.v2";
    public static final String LIBERACAO_ROUTING_KEY = "catalog.reserva.liberar.v2";

    private TopologiaCatalog() {}

    public static void declararExchange(Channel channel) throws IOException {
        channel.exchangeDeclare(EXCHANGE, "topic", true);
    }

    public static void declararComandos(Channel channel) throws IOException {
        channel.exchangeDeclare(COMANDOS_EXCHANGE, "topic", true);
        channel.queueDeclare(RESERVA_FILA, true, false, false, null);
        channel.queueDeclare(RESERVA_FALHAS_FILA, true, false, false, null);
        channel.queueBind(RESERVA_FILA, COMANDOS_EXCHANGE, RESERVA_ROUTING_KEY);
        channel.queueDeclare(MOVIMENTO_FILA, true, false, false, null);
        channel.queueDeclare(MOVIMENTO_FALHAS_FILA, true, false, false, null);
        channel.queueBind(MOVIMENTO_FILA, COMANDOS_EXCHANGE, USO_ROUTING_KEY);
        channel.queueBind(MOVIMENTO_FILA, COMANDOS_EXCHANGE, LIBERACAO_ROUTING_KEY);
    }
}
