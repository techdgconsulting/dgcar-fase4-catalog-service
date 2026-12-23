package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.domain.ReservaIntegral.Item;
import br.com.dgcar.catalog.domain.ContextoSaga;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.sql.DataSource;

/** Consumo, liberação e registro do fato em transações locais. */
public final class PostgresMovimentoReservaRepository {
    private final DataSource dataSource;

    public PostgresMovimentoReservaRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource);
    }

    /** Persiste a evidência antes da confirmação da entrega, sem alterar a reserva. */
    public void registrarRejeicao(ContextoSaga contexto, UUID operacaoId, UUID reservaId, UUID osId,
                                  byte[] corpo, RuntimeException falha) throws SQLException {
        String codigo = falha instanceof ArithmeticException ? "LIMITE_ARITMETICO" : "VALIDACAO_NEGOCIO";
        String motivo = falha instanceof ArithmeticException ? "Quantidade total excede o limite permitido" : falha.getMessage();
        if (motivo == null || motivo.isBlank()) motivo = "Comando de movimento rejeitado";
        if (motivo.length() > 500) motivo = motivo.substring(0, 500);
        final String hash;
        try { hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(corpo)); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
        try (var c = dataSource.getConnection(); var q = c.prepareStatement("""
                INSERT INTO catalog_rejeicoes_movimento
                  (mensagem_id, conteudo_sha256, reserva_id, operacao_id, saga_id, os_id, codigo, motivo, comando)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb)) ON CONFLICT DO NOTHING
                """)) {
            q.setObject(1, contexto.causationId()); q.setString(2, hash); q.setObject(3, reservaId);
            q.setObject(4, operacaoId); q.setObject(5, contexto.sagaId()); q.setObject(6, osId);
            q.setString(7, codigo); q.setString(8, motivo); q.setString(9, new String(corpo, StandardCharsets.UTF_8));
            q.executeUpdate();
        }
    }

    public void consumir(ContextoSaga contexto, UUID operacaoId, UUID reservaId, UUID osId, List<Item> itens) throws SQLException {
        Objects.requireNonNull(itens, "itens");
        if (itens.isEmpty()) throw new IllegalArgumentException("Informe peças consumidas");
        Map<Long, Integer> quantidades = new TreeMap<>();
        for (Item item : itens) {
            Objects.requireNonNull(item, "item");
            quantidades.merge(item.pecaId(), item.quantidade(), Math::addExact);
        }
        movimentar(contexto, operacaoId, reservaId, osId, "CONSUMO", quantidades);
    }

    public void liberar(ContextoSaga contexto, UUID operacaoId, UUID reservaId, UUID osId) throws SQLException {
        movimentar(contexto, operacaoId, reservaId, osId, "LIBERACAO", Map.of());
    }

    private void movimentar(ContextoSaga contexto, UUID operacaoId, UUID reservaId, UUID osEsperada, String tipo, Map<Long, Integer> itens) throws SQLException {
        Objects.requireNonNull(contexto, "contexto");
        Objects.requireNonNull(operacaoId, "operacaoId");
        Objects.requireNonNull(reservaId, "reservaId");
        Objects.requireNonNull(osEsperada, "osId");
        String solicitacao = tipo + "|" + reservaId + "|" + contexto.sagaId() + "|" + osEsperada + "|" + itens;
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (var ins = conn.prepareStatement("INSERT INTO catalog_movimentos_reserva (operacao_id, reserva_id, tipo, solicitacao) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING")) {
                    ins.setObject(1, operacaoId); ins.setObject(2, reservaId); ins.setString(3, tipo); ins.setString(4, solicitacao); ins.executeUpdate();
                }
                try (var q = conn.prepareStatement("SELECT solicitacao, concluida FROM catalog_movimentos_reserva WHERE operacao_id = ? FOR UPDATE")) {
                    q.setObject(1, operacaoId);
                    try (var rs = q.executeQuery()) {
                        if (!rs.next()) throw new SQLException("Operação não encontrada");
                        if (!solicitacao.equals(rs.getString(1))) throw new IllegalArgumentException("Identificador de operação já utilizado com outra solicitação");
                        if (rs.getBoolean(2)) { conn.commit(); return; }
                    }
                }
                UUID tentativa;
                UUID osId;
                try (var q = conn.prepareStatement("SELECT operacao_id, os_id, saga_id FROM catalog_tentativas_reserva WHERE reserva_id = ? AND resultado = 'RESERVADA' FOR UPDATE")) {
                    q.setObject(1, reservaId);
                    try (var rs = q.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Reserva não encontrada");
                        tentativa = rs.getObject(1, UUID.class);
                        osId = rs.getObject(2, UUID.class);
                        if (!contexto.sagaId().equals(rs.getObject(3, UUID.class))) throw new IllegalArgumentException("Reserva pertence a outra Saga");
                        if (!osId.equals(osEsperada)) throw new IllegalArgumentException("Reserva pertence a outra OS");
                    }
                }
                Map<Long, Integer> saldos = new TreeMap<>();
                try (var q = conn.prepareStatement("SELECT peca_id, quantidade - quantidade_consumida - quantidade_liberada FROM catalog_tentativa_itens WHERE operacao_id = ? ORDER BY peca_id FOR UPDATE")) {
                    q.setObject(1, tentativa);
                    try (var rs = q.executeQuery()) { while (rs.next()) saldos.put(rs.getLong(1), rs.getInt(2)); }
                }
                Map<Long, Integer> movimentos = "LIBERACAO".equals(tipo) ? saldos : itens;
                for (var item : movimentos.entrySet()) {
                    if (!saldos.containsKey(item.getKey()) || item.getValue() > saldos.get(item.getKey())) {
                        throw new IllegalArgumentException("Quantidade excede saldo reservado para peça " + item.getKey());
                    }
                }
                for (var item : movimentos.entrySet()) {
                    int quantidade = item.getValue();
                    if (quantidade == 0) continue;
                    String coluna = "CONSUMO".equals(tipo) ? "quantidade_consumida" : "quantidade_liberada";
                    try (var q = conn.prepareStatement("UPDATE catalog_tentativa_itens SET " + coluna + " = " + coluna + " + ? WHERE operacao_id = ? AND peca_id = ?")) {
                        q.setInt(1, quantidade); q.setObject(2, tentativa); q.setLong(3, item.getKey()); q.executeUpdate();
                    }
                    String sql = "CONSUMO".equals(tipo)
                            ? "UPDATE catalog_pecas SET quantidade_estoque = quantidade_estoque - ?, quantidade_reservada = quantidade_reservada - ? WHERE id = ?"
                            : "UPDATE catalog_pecas SET quantidade_reservada = quantidade_reservada - ? WHERE id = ?";
                    try (var q = conn.prepareStatement(sql)) {
                        q.setInt(1, quantidade);
                        if ("CONSUMO".equals(tipo)) { q.setInt(2, quantidade); q.setLong(3, item.getKey()); }
                        else { q.setLong(2, item.getKey()); }
                        if (q.executeUpdate() != 1) throw new SQLException("Peça reservada não encontrada");
                    }
                }
                try (var q = conn.prepareStatement("UPDATE catalog_movimentos_reserva SET concluida = TRUE WHERE operacao_id = ?")) {
                    q.setObject(1, operacaoId); q.executeUpdate();
                }
                // Itens dos movimentos precisam refletir quantidades efetivas, não a reserva original.
                String sqlEvento = "INSERT INTO catalog_outbox (evento_id, operacao_id, tipo, saga_id, correlation_id, causation_id, os_id, reserva_id, itens) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)";
                StringBuilder json = new StringBuilder("[");
                boolean primeiro = true;
                for (var item : movimentos.entrySet()) {
                    if (item.getValue() == 0) continue;
                    if (!primeiro) json.append(',');
                    primeiro = false;
                    json.append("{\"pecaId\":").append(item.getKey()).append(",\"quantidade\":").append(item.getValue()).append('}');
                }
                json.append(']');
                try (var q = conn.prepareStatement(sqlEvento)) {
                    q.setObject(1, UUID.randomUUID()); q.setObject(2, operacaoId);
                    q.setString(3, "CONSUMO".equals(tipo) ? "PecasBaixadas" : "ReservaLiberada");
                    q.setObject(4, contexto.sagaId()); q.setString(5, contexto.correlationId()); q.setObject(6, contexto.causationId());
                    q.setObject(7, osId); q.setObject(8, reservaId); q.setString(9, json.toString()); q.executeUpdate();
                }
                conn.commit();
            } catch (SQLException | RuntimeException ex) {
                try { conn.rollback(); } catch (SQLException rollback) { ex.addSuppressed(rollback); }
                throw ex;
            }
        }
    }
}
