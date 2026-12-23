package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.domain.ReservaIntegral;
import br.com.dgcar.catalog.domain.ContextoSaga;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import javax.sql.DataSource;

/** Reserva e registra o fato em uma única transação. */
public final class PostgresReservaRepository {
    private final DataSource dataSource;

    public PostgresReservaRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource);
    }

    public record Resultado(UUID reservaId, List<Long> indisponiveis) {
        public Resultado { indisponiveis = List.copyOf(indisponiveis); }
        public boolean reservada() { return reservaId != null; }
    }

    public Resultado reservar(ContextoSaga contexto, UUID operacaoId, UUID osId, long orcamentoId,
                               int orcamentoVersao, List<ReservaIntegral.Item> itens) throws SQLException {
        Objects.requireNonNull(contexto, "contexto");
        Objects.requireNonNull(operacaoId, "operacaoId");
        Objects.requireNonNull(itens, "itens");
        if (osId == null || orcamentoId <= 0 || orcamentoVersao <= 0 || itens.isEmpty())
            throw new IllegalArgumentException("OS, orçamento, versão e itens são obrigatórios");
        Map<Long, Integer> quantidades = new TreeMap<>();
        for (var item : itens) {
            Objects.requireNonNull(item, "item");
            quantidades.merge(item.pecaId(), item.quantidade(), Math::addExact);
        }
        String fingerprint = fingerprint(contexto.sagaId(), osId, orcamentoId, orcamentoVersao, quantidades);
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (var ins = conn.prepareStatement("INSERT INTO catalog_tentativas_reserva (operacao_id, os_id, fingerprint, resultado, saga_id, orcamento_id, orcamento_versao) VALUES (?, ?, ?, 'PENDENTE', ?, ?, ?) ON CONFLICT DO NOTHING")) {
                    ins.setObject(1, operacaoId); ins.setObject(2, osId); ins.setString(3, fingerprint);
                    ins.setObject(4, contexto.sagaId());
                    ins.setLong(5, orcamentoId); ins.setInt(6, orcamentoVersao);
                    ins.executeUpdate();
                }
                try (var query = conn.prepareStatement("SELECT fingerprint, resultado, reserva_id FROM catalog_tentativas_reserva WHERE operacao_id = ? FOR UPDATE")) {
                    query.setObject(1, operacaoId);
                    try (var row = query.executeQuery()) {
                        if (!row.next()) throw new SQLException("Tentativa de reserva não encontrada");
                        if (!fingerprint.equals(row.getString(1))) throw new IllegalArgumentException("Identificador de operação já utilizado com outra solicitação");
                        if (!"PENDENTE".equals(row.getString(2))) {
                            UUID reserva = row.getObject(3, UUID.class);
                            var anterior = new Resultado(reserva, indisponiveis(conn, operacaoId));
                            conn.commit();
                            return anterior;
                        }
                    }
                }
                List<Long> faltantes = new ArrayList<>();
                // Ordenação determinística evita ciclos de bloqueio entre reservas de múltiplas peças.
                for (var item : quantidades.entrySet()) {
                    // Serializa com a exclusão administrativa; itens antigos sem cadastro de preço
                    // mantêm o comportamento anterior da reserva.
                    if(EstadoPeca.bloquear(conn,item.getKey())==EstadoPeca.Estado.INATIVA){faltantes.add(item.getKey());continue;}
                    try (var query = conn.prepareStatement("SELECT quantidade_estoque - quantidade_reservada FROM catalog_pecas WHERE id = ? FOR UPDATE")) {
                        query.setLong(1, item.getKey());
                        try (var row = query.executeQuery()) {
                            if (!row.next() || row.getInt(1) < item.getValue()) faltantes.add(item.getKey());
                        }
                    }
                }
                UUID reservaId = faltantes.isEmpty() ? UUID.randomUUID() : null;
                for (var item : quantidades.entrySet()) {
                    try (var ins = conn.prepareStatement("INSERT INTO catalog_tentativa_itens (operacao_id, peca_id, quantidade, indisponivel) VALUES (?, ?, ?, ?)")) {
                        ins.setObject(1, operacaoId); ins.setLong(2, item.getKey()); ins.setInt(3, item.getValue());
                        ins.setBoolean(4, faltantes.contains(item.getKey())); ins.executeUpdate();
                    }
                    if (reservaId != null) {
                        try (var update = conn.prepareStatement("UPDATE catalog_pecas SET quantidade_reservada = quantidade_reservada + ? WHERE id = ?")) {
                            update.setInt(1, item.getValue()); update.setLong(2, item.getKey()); update.executeUpdate();
                        }
                    }
                }
                try (var update = conn.prepareStatement("UPDATE catalog_tentativas_reserva SET resultado = ?, reserva_id = ? WHERE operacao_id = ?")) {
                    update.setString(1, reservaId == null ? "INSUFICIENTE" : "RESERVADA");
                    update.setObject(2, reservaId); update.setObject(3, operacaoId); update.executeUpdate();
                }
                OutboxEstoque.inserir(conn, contexto, operacaoId, reservaId == null ? "EstoqueInsuficiente" : "PecasReservadas",
                        osId, reservaId, operacaoId, reservaId == null);
                conn.commit();
                return new Resultado(reservaId, faltantes);
            } catch (SQLException | RuntimeException ex) {
                try { conn.rollback(); } catch (SQLException rollback) { ex.addSuppressed(rollback); }
                throw ex;
            }
        }
    }

    private static List<Long> indisponiveis(Connection conn, UUID operacaoId) throws SQLException {
        List<Long> resultado = new ArrayList<>();
        try (var query = conn.prepareStatement("SELECT peca_id FROM catalog_tentativa_itens WHERE operacao_id = ? AND indisponivel ORDER BY peca_id")) {
            query.setObject(1, operacaoId);
            try (var rows = query.executeQuery()) { while (rows.next()) resultado.add(rows.getLong(1)); }
        }
        return resultado;
    }

    private static String fingerprint(UUID sagaId, UUID osId, long orcamentoId, int orcamentoVersao, Map<Long, Integer> itens) {
        StringBuilder canonical = new StringBuilder().append(sagaId).append('|').append(osId)
                .append('|').append(orcamentoId).append('|').append(orcamentoVersao);
        itens.forEach((id, quantidade) -> canonical.append('|').append(id).append(':').append(quantidade));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
}
