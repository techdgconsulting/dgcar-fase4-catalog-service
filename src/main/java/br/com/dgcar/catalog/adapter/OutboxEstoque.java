package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.domain.ContextoSaga;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

/** Registro transacional dos fatos; a entrega e o envelope de integração são separados. */
final class OutboxEstoque {
    private OutboxEstoque() {}

    static void inserir(Connection conn, ContextoSaga contexto, UUID operacaoId, String tipo, UUID osId,
                        UUID reservaId, UUID tentativaId, boolean apenasIndisponiveis) throws SQLException {
        String sql = """
            INSERT INTO catalog_outbox (evento_id, operacao_id, tipo, saga_id, correlation_id, causation_id, os_id, reserva_id, itens)
            SELECT ?, ?, ?, ?, ?, ?, ?, ?, COALESCE(jsonb_agg(jsonb_build_object(
                'pecaId', peca_id, 'quantidade', quantidade) ORDER BY peca_id), '[]'::jsonb)
            FROM catalog_tentativa_itens WHERE operacao_id = ? AND (? = false OR indisponivel)
            """;
        try (var stmt = conn.prepareStatement(sql)) {
            stmt.setObject(1, UUID.randomUUID()); stmt.setObject(2, operacaoId);
            stmt.setString(3, tipo); stmt.setObject(4, contexto.sagaId()); stmt.setString(5, contexto.correlationId());
            stmt.setObject(6, contexto.causationId()); stmt.setObject(7, osId); stmt.setObject(8, reservaId);
            stmt.setObject(9, tentativaId); stmt.setBoolean(10, apenasIndisponiveis);
            stmt.executeUpdate();
        }
    }
}
