package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.domain.ContextoSaga;
import br.com.dgcar.catalog.domain.ReservaIntegral.Item;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ConnectionFactory;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Consome registro de uso e liberação; falhas técnicas preservam a entrega para retentativa. */
public final class ConsumidorMovimentoRabbit {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ConnectionFactory factory;
    private final PostgresMovimentoReservaRepository movimentos;
    private final long confirmacaoMs;

    public ConsumidorMovimentoRabbit(ConnectionFactory factory, PostgresMovimentoReservaRepository movimentos, long confirmacaoMs) {
        this.factory = Objects.requireNonNull(factory);
        this.movimentos = Objects.requireNonNull(movimentos);
        if (confirmacaoMs <= 0) throw new IllegalArgumentException("timeout deve ser positivo");
        this.confirmacaoMs = confirmacaoMs;
    }

    public boolean consumirUm() throws IOException, TimeoutException, SQLException, InterruptedException {
        try (var conn = factory.newConnection(); var canal = conn.createChannel()) {
            TopologiaCatalog.declararComandos(canal);
            var entrega = canal.basicGet(TopologiaCatalog.MOVIMENTO_FILA, false);
            if (entrega == null) return false;
            Comando comando = null;
            try {
                comando = decodificar(entrega.getBody());
                if ("RegistrarUsoPecas".equals(comando.tipo()))
                    movimentos.consumir(comando.contexto(), comando.operacaoId(), comando.reservaId(), comando.osId(), comando.itens());
                else
                    movimentos.liberar(comando.contexto(), comando.operacaoId(), comando.reservaId(), comando.osId());
                canal.basicAck(entrega.getEnvelope().getDeliveryTag(), false);
            } catch (IllegalArgumentException | ArithmeticException ex) {
                if (comando != null)
                    movimentos.registrarRejeicao(comando.contexto(), comando.operacaoId(), comando.reservaId(), comando.osId(), entrega.getBody(), ex);
                canal.confirmSelect();
                AtomicBoolean devolvida = new AtomicBoolean();
                canal.addReturnListener((code, text, exchange, key, props, body) -> devolvida.set(true));
                var props = new AMQP.BasicProperties.Builder().contentType("application/json").deliveryMode(2).build();
                canal.basicPublish("", TopologiaCatalog.MOVIMENTO_FALHAS_FILA, true, props, entrega.getBody());
                canal.waitForConfirmsOrDie(confirmacaoMs);
                if (devolvida.get()) throw new IOException("Comando inválido sem rota para fila de falhas");
                canal.basicAck(entrega.getEnvelope().getDeliveryTag(), false);
            }
            return true;
        }
    }

    private record Comando(String tipo, ContextoSaga contexto, UUID operacaoId, UUID reservaId, UUID osId, List<Item> itens) {}

    private static Comando decodificar(byte[] corpo) {
        if (corpo.length > 65536) throw new IllegalArgumentException("Comando excede limite");
        try {
            JsonNode raiz = JSON.readTree(corpo);
            if (raiz == null || !raiz.isObject()) throw new IllegalArgumentException("Envelope inválido");
            String tipo = texto(raiz, "type");
            if ((!"RegistrarUsoPecas".equals(tipo) && !"LiberarReserva".equals(tipo)) || numero(raiz, "version") != 2)
                throw new IllegalArgumentException("Tipo ou versão inválidos");
            UUID messageId = UUID.fromString(texto(raiz, "messageId"));
            UUID sagaId = UUID.fromString(texto(raiz, "sagaId"));
            Instant.parse(texto(raiz, "occurredAt"));
            var contexto = new ContextoSaga(sagaId, texto(raiz, "correlationId"), messageId);
            UUID osId = UUID.fromString(texto(raiz, "osId"));
            JsonNode payload = raiz.path("payload");
            UUID operacao = UUID.fromString(texto(payload, "operationId"));
            UUID reserva = UUID.fromString(texto(payload, "reservaId"));
            var itens = new ArrayList<Item>();
            if ("RegistrarUsoPecas".equals(tipo)) {
                JsonNode array = payload.path("itens");
                if (!array.isArray() || array.isEmpty() || array.size() > 1000) throw new IllegalArgumentException("Itens inválidos");
                for (JsonNode item : array) {
                    long qtd = numero(item, "quantidade");
                    if (qtd > Integer.MAX_VALUE) throw new IllegalArgumentException("Quantidade inválida");
                    itens.add(new Item(numero(item, "pecaId"), (int) qtd));
                }
            }
            return new Comando(tipo, contexto, operacao, reserva, osId, itens);
        } catch (IllegalArgumentException ex) { throw ex; }
        catch (Exception ex) { throw new IllegalArgumentException("Comando inválido", ex); }
    }

    private static String texto(JsonNode no, String campo) {
        JsonNode valor = no.path(campo);
        if (!valor.isTextual() || valor.textValue().isBlank()) throw new IllegalArgumentException("Campo inválido: " + campo);
        return valor.textValue();
    }

    private static long numero(JsonNode no, String campo) {
        JsonNode valor = no.path(campo);
        if (!valor.isIntegralNumber() || !valor.canConvertToLong() || valor.longValue() <= 0)
            throw new IllegalArgumentException("Campo inválido: " + campo);
        return valor.longValue();
    }
}
