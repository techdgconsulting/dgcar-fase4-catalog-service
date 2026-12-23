package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.domain.ReservaIntegral.Item;
import br.com.dgcar.catalog.domain.ContextoSaga;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class PostgresReservaRepositoryTest {
    private static final ContextoSaga CONTEXTO = new ContextoSaga(UUID.randomUUID(), "teste-correlacao", null);
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    private final PGSimpleDataSource ds = new PGSimpleDataSource();

    @BeforeEach void preparar() throws Exception {
        ds.setURL(postgres.getJdbcUrl()); ds.setUser(postgres.getUsername()); ds.setPassword(postgres.getPassword());
        try (var conn = ds.getConnection(); var stmt = conn.createStatement()) {
            stmt.execute("DROP TABLE IF EXISTS catalog_reposicoes, catalog_rejeicoes_movimento, catalog_consultas_precos, catalog_baixas_administrativas, catalog_detalhes_pecas, catalog_detalhes_servicos, catalog_estoque_minimo, catalog_item_versoes, catalog_itens, catalog_outbox, catalog_movimentos_reserva, catalog_tentativa_itens, catalog_tentativas_reserva, catalog_pecas, flyway_schema_history CASCADE");
            stmt.execute("DROP SEQUENCE IF EXISTS catalog_peca_id_seq, catalog_servico_id_seq");
        }
        MigracoesCatalog.aplicar(ds);
        MigracoesCatalog.aplicar(ds);
        try (var conn = ds.getConnection(); var stmt = conn.createStatement()) {
            stmt.execute("INSERT INTO catalog_pecas (id, quantidade_estoque) VALUES (1, 3), (2, 1)");
        }
    }

    @Test void reservaIntegralEReentregaNaoDuplicam() throws Exception {
        var repo = new PostgresReservaRepository(ds);
        UUID id = UUID.randomUUID();
        var primeira = repo.reservar(CONTEXTO, id, UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 2), new Item(2, 1)));
        assertTrue(primeira.reservada());
        assertEquals(primeira, repo.reservar(CONTEXTO, id, UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(2, 1), new Item(1, 2))));
        assertEquals(2, reservado(1));
        assertThrows(IllegalArgumentException.class, () -> repo.reservar(CONTEXTO, id, UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 1))));
    }

    @Test void insuficienciaNaoReservaNenhumItemEReentregaMantemResultado() throws Exception {
        var repo = new PostgresReservaRepository(ds);
        UUID id = UUID.randomUUID();
        var primeira = repo.reservar(CONTEXTO, id, UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 2), new Item(2, 2)));
        assertFalse(primeira.reservada());
        assertEquals(List.of(2L), primeira.indisponiveis());
        assertEquals(0, reservado(1));
        assertEquals(primeira, repo.reservar(CONTEXTO, id, UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 2), new Item(2, 2))));
    }

    @Test void solicitacoesConcorrentesNaoReservamMaisQueEstoque() throws Exception {
        var repo = new PostgresReservaRepository(ds);
        var inicio = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> { inicio.await(); return repo.reservar(CONTEXTO, UUID.randomUUID(), UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 2))); });
            var b = pool.submit(() -> { inicio.await(); return repo.reservar(CONTEXTO, UUID.randomUUID(), UUID.fromString("00000000-0000-0000-0000-000000000002"), 100, 1, List.of(new Item(1, 2))); });
            inicio.countDown();
            assertNotEquals(a.get().reservada(), b.get().reservada());
            assertEquals(2, reservado(1));
        } finally { pool.shutdownNow(); }
    }

    @Test void aposReposicaoNovaTentativaReservaTodosOsItens() throws Exception {
        var repo = new PostgresReservaRepository(ds);
        var itens = List.of(new Item(1, 2), new Item(2, 2));
        UUID tentativaAnterior = UUID.randomUUID();
        assertFalse(repo.reservar(CONTEXTO, tentativaAnterior, UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, itens).reservada());
        try (var conn = ds.getConnection(); var stmt = conn.createStatement()) {
            stmt.execute("UPDATE catalog_pecas SET quantidade_estoque = 2 WHERE id = 2");
        }
        assertFalse(repo.reservar(CONTEXTO, tentativaAnterior, UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, itens).reservada());
        assertTrue(repo.reservar(CONTEXTO, UUID.randomUUID(), UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, itens).reservada());
        assertEquals(2, reservado(1));
        assertEquals(2, reservado(2));
    }

    @Test void consumoIdempotenteELiberacaoPreservamPecasJaUtilizadas() throws Exception {
        var reserva = new PostgresReservaRepository(ds).reservar(CONTEXTO, UUID.randomUUID(), UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 3), new Item(2, 1))).reservaId();
        var repo = new PostgresMovimentoReservaRepository(ds);
        UUID consumo = UUID.randomUUID();
        repo.consumir(CONTEXTO, consumo, reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"), List.of(new Item(1, 1)));
        repo.consumir(CONTEXTO, consumo, reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"), List.of(new Item(1, 1)));
        assertThrows(IllegalArgumentException.class, () -> repo.consumir(CONTEXTO, consumo, reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"), List.of(new Item(1, 2))));
        UUID liberacao = UUID.randomUUID();
        repo.liberar(CONTEXTO, liberacao, reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"));
        repo.liberar(CONTEXTO, liberacao, reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"));
        assertEquals(0, reservado(1));
        assertEquals(0, reservado(2));
        assertEquals(2, estoque(1));
        assertEquals(1, estoque(2));
        assertThrows(IllegalArgumentException.class, () -> repo.consumir(CONTEXTO, UUID.randomUUID(), reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"), List.of(new Item(1, 1))));
    }

    @Test void consumoMaiorQueSaldoReverteTodaOperacao() throws Exception {
        var reserva = new PostgresReservaRepository(ds).reservar(CONTEXTO, UUID.randomUUID(), UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 2), new Item(2, 1))).reservaId();
        var repo = new PostgresMovimentoReservaRepository(ds);
        assertThrows(IllegalArgumentException.class, () -> repo.consumir(CONTEXTO, UUID.randomUUID(), reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"), List.of(new Item(1, 1), new Item(2, 2))));
        assertEquals(3, estoque(1));
        assertEquals(2, reservado(1));
    }

    @Test void falhaNoOutboxReverteReservaEEstoque() throws Exception {
        try (var conn = ds.getConnection(); var stmt = conn.createStatement()) {
            stmt.execute("ALTER TABLE catalog_outbox ADD CONSTRAINT teste_falha CHECK (tipo <> 'PecasReservadas')");
        }
        UUID operacao = UUID.randomUUID();
        assertThrows(java.sql.SQLException.class, () -> new PostgresReservaRepository(ds)
                .reservar(CONTEXTO, operacao, UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 2))));
        assertEquals(0, reservado(1));
        try (var conn = ds.getConnection(); var q = conn.prepareStatement("SELECT count(*) FROM catalog_tentativas_reserva WHERE operacao_id = ?")) {
            q.setObject(1, operacao);
            try (var rs = q.executeQuery()) { assertTrue(rs.next()); assertEquals(0, rs.getInt(1)); }
        }
    }

    @Test void falhaNoOutboxReverteBaixaEPermiteRepetirOperacao() throws Exception {
        var reserva = new PostgresReservaRepository(ds).reservar(CONTEXTO, UUID.randomUUID(), UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 2))).reservaId();
        UUID operacao = UUID.randomUUID();
        var movimentos = new PostgresMovimentoReservaRepository(ds);
        try (var conn = ds.getConnection(); var stmt = conn.createStatement()) {
            stmt.execute("ALTER TABLE catalog_outbox ADD CONSTRAINT teste_falha CHECK (tipo <> 'PecasBaixadas')");
        }
        assertThrows(java.sql.SQLException.class, () -> movimentos.consumir(CONTEXTO, operacao, reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"), List.of(new Item(1, 1))));
        assertEquals(3, estoque(1));
        assertEquals(2, reservado(1));
        try (var conn = ds.getConnection(); var stmt = conn.createStatement()) {
            stmt.execute("ALTER TABLE catalog_outbox DROP CONSTRAINT teste_falha");
        }
        movimentos.consumir(CONTEXTO, operacao, reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"), List.of(new Item(1, 1)));
        assertEquals(2, estoque(1));
        assertEquals(1, reservado(1));
    }

    @Test void outraSagaNaoPodeConsumirReserva() throws Exception {
        var reserva = new PostgresReservaRepository(ds).reservar(CONTEXTO, UUID.randomUUID(), UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 2))).reservaId();
        var outra = new ContextoSaga(UUID.randomUUID(), "outra", null);
        assertThrows(IllegalArgumentException.class, () -> new PostgresMovimentoReservaRepository(ds)
                .consumir(outra, UUID.randomUUID(), reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"), List.of(new Item(1, 1))));
        assertEquals(2, reservado(1));
    }

    @Test void reentregasNaoCriamEventosDuplicados() throws Exception {
        var repo = new PostgresReservaRepository(ds);
        UUID tentativa = UUID.randomUUID();
        var reserva = repo.reservar(CONTEXTO, tentativa, UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 2))).reservaId();
        repo.reservar(CONTEXTO, tentativa, UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 2)));
        var movimentos = new PostgresMovimentoReservaRepository(ds);
        UUID uso = UUID.randomUUID();
        movimentos.consumir(CONTEXTO, uso, reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"), List.of(new Item(1, 1)));
        movimentos.consumir(CONTEXTO, uso, reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"), List.of(new Item(1, 1)));
        movimentos.liberar(CONTEXTO, UUID.randomUUID(), reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"));
        try (var conn = ds.getConnection(); var stmt = conn.createStatement(); var rs = stmt.executeQuery("SELECT tipo, itens::text FROM catalog_outbox ORDER BY criado_em, evento_id")) {
            var eventos = new java.util.HashMap<String, String>();
            while (rs.next()) assertNull(eventos.put(rs.getString(1), rs.getString(2)));
            assertEquals(3, eventos.size());
            assertTrue(eventos.get("PecasBaixadas").contains("\"quantidade\": 1"));
            assertTrue(eventos.get("ReservaLiberada").contains("\"quantidade\": 1"));
        }
    }

    @Test void consumoEEncerramentoConcorrentesNaoExcedemReserva() throws Exception {
        var reserva = new PostgresReservaRepository(ds).reservar(CONTEXTO, UUID.randomUUID(), UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 2))).reservaId();
        var repo = new PostgresMovimentoReservaRepository(ds);
        var inicio = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var consumo = pool.submit(() -> {
                inicio.await();
                try { repo.consumir(CONTEXTO, UUID.randomUUID(), reserva, UUID.fromString("00000000-0000-0000-0000-000000000001"), List.of(new Item(1, 1))); return true; }
                catch (IllegalArgumentException ex) { return false; }
            });
            var liberacao = pool.submit(() -> { inicio.await(); repo.liberar(CONTEXTO, UUID.randomUUID(), reserva, UUID.fromString("00000000-0000-0000-0000-000000000001")); return true; });
            inicio.countDown();
            boolean consumiu = consumo.get();
            assertTrue(liberacao.get());
            assertEquals(0, reservado(1));
            assertEquals(consumiu ? 2 : 3, estoque(1));
        } finally { pool.shutdownNow(); }
    }

    private int reservado(long id) throws Exception {
        try (var conn = ds.getConnection(); var q = conn.prepareStatement("SELECT quantidade_reservada FROM catalog_pecas WHERE id = ?")) {
            q.setLong(1, id);
            try (var rs = q.executeQuery()) { assertTrue(rs.next()); return rs.getInt(1); }
        }
    }

    private int estoque(long id) throws Exception {
        try (var conn = ds.getConnection(); var q = conn.prepareStatement("SELECT quantidade_estoque FROM catalog_pecas WHERE id = ?")) {
            q.setLong(1, id);
            try (var rs = q.executeQuery()) { assertTrue(rs.next()); return rs.getInt(1); }
        }
    }
}
