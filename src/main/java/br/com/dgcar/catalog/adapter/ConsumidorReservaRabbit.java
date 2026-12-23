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
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Consome uma mensagem por ciclo; erros técnicos são propagados para retentativa. */
public final class ConsumidorReservaRabbit {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ConnectionFactory factory;
    private final PostgresReservaRepository reservas;
    private final long confirmacaoMs;

    public ConsumidorReservaRabbit(ConnectionFactory factory, PostgresReservaRepository reservas, long confirmacaoMs) {
        this.factory = Objects.requireNonNull(factory);
        this.reservas = Objects.requireNonNull(reservas);
        if (confirmacaoMs <= 0) throw new IllegalArgumentException("timeout deve ser positivo");
        this.confirmacaoMs = confirmacaoMs;
    }

    public boolean consumirUm() throws IOException, TimeoutException, SQLException, InterruptedException {
        try (var conexao = factory.newConnection(); var canal = conexao.createChannel()) {
            TopologiaCatalog.declararComandos(canal);
            var entrega = canal.basicGet(TopologiaCatalog.RESERVA_FILA, false);
            if (entrega == null) return false;
            try {
                Comando comando = decodificar(entrega.getBody());
                reservas.reservar(comando.contexto(), comando.operacaoId(), comando.osId(),
                        comando.orcamentoId(), comando.orcamentoVersao(), comando.itens());
                canal.basicAck(entrega.getEnvelope().getDeliveryTag(), false);
            } catch (IllegalArgumentException | ArithmeticException ex) {
                // Confirma o envio à fila de falhas antes de reconhecer o comando original.
                canal.confirmSelect();
                AtomicBoolean devolvida = new AtomicBoolean();
                canal.addReturnListener((code, text, exchange, key, properties, body) -> devolvida.set(true));
                var propriedades = new AMQP.BasicProperties.Builder().contentType("application/json").deliveryMode(2).build();
                canal.basicPublish("", TopologiaCatalog.RESERVA_FALHAS_FILA, true, propriedades, entrega.getBody());
                canal.waitForConfirmsOrDie(confirmacaoMs);
                if (devolvida.get()) throw new IOException("Comando inválido sem rota para fila de falhas");
                canal.basicAck(entrega.getEnvelope().getDeliveryTag(), false);
            }
            return true;
        }
    }

    private record Comando(ContextoSaga contexto, UUID operacaoId, UUID osId, long orcamentoId,
                            int orcamentoVersao, java.util.List<Item> itens) {}

    private static Comando decodificar(byte[] corpo) {
        if (corpo.length > 65536) throw new IllegalArgumentException("Comando excede limite");
        try {
            JsonNode raiz = JSON.readTree(corpo);
            if (raiz == null || !raiz.isObject() || !"SolicitarReservaPecas".equals(texto(raiz, "type"))
                    || numero(raiz, "version") != 2) throw new IllegalArgumentException("Tipo ou versão inválidos");
            UUID messageId = UUID.fromString(texto(raiz, "messageId"));
            UUID sagaId = UUID.fromString(texto(raiz, "sagaId"));
            Instant.parse(texto(raiz, "occurredAt"));
            var contexto = new ContextoSaga(sagaId, texto(raiz, "correlationId"), messageId);
            UUID osId = UUID.fromString(texto(raiz, "osId"));
            JsonNode payload = raiz.path("payload");
            UUID operacao = UUID.fromString(texto(payload, "operationId"));
            long orcamento = numero(payload, "orcamentoId");
            long versao = numero(payload, "orcamentoVersao");
            if (versao > Integer.MAX_VALUE) throw new IllegalArgumentException("Versão de orçamento inválida");
            JsonNode array = payload.path("itens");
            if (!array.isArray() || array.isEmpty() || array.size() > 1000) throw new IllegalArgumentException("Itens inválidos");
            var itens = new ArrayList<Item>();
            for (JsonNode item : array) {
                long qtd = numero(item, "quantidade");
                if (qtd > Integer.MAX_VALUE) throw new IllegalArgumentException("Quantidade inválida");
                itens.add(new Item(numero(item, "pecaId"), (int) qtd));
            }
            return new Comando(contexto, operacao, osId, orcamento, (int) versao, itens);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Comando inválido", ex);
        }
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
