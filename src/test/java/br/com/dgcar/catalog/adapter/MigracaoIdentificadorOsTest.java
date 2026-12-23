package br.com.dgcar.catalog.adapter;

import static org.junit.jupiter.api.Assertions.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class MigracaoIdentificadorOsTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    @Test void naoInventaMapeamentoDeOsLegada() throws Exception {
        var ds = new PGSimpleDataSource(); ds.setURL(postgres.getJdbcUrl()); ds.setUser(postgres.getUsername()); ds.setPassword(postgres.getPassword());
        Flyway.configure().dataSource(ds).target("4").load().migrate();
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.execute("INSERT INTO catalog_tentativas_reserva (operacao_id,os_id,fingerprint,resultado,saga_id,orcamento_id,orcamento_versao) VALUES ('00000000-0000-0000-0000-000000000001',1,'teste','PENDENTE','00000000-0000-0000-0000-000000000002',1,1)");
        }
        var erro = assertThrows(org.flywaydb.core.api.FlywayException.class, () -> MigracoesCatalog.aplicar(ds));
        assertTrue(erro.getMessage().contains("mapeamento e reconciliação"));
        try (var c = ds.getConnection(); var s = c.createStatement(); var r = s.executeQuery("SELECT os_id FROM catalog_tentativas_reserva")) {
            assertTrue(r.next()); assertEquals(1, r.getLong(1));
        }
    }
}
