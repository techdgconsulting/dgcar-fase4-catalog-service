package br.com.dgcar.catalog.adapter;

import java.util.Objects;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;

/** Aplica as migrations versionadas ao banco exclusivo do Catalog. */
public final class MigracoesCatalog {
    private MigracoesCatalog() {}

    public static void aplicar(DataSource dataSource) {
        Flyway.configure().dataSource(Objects.requireNonNull(dataSource)).load().migrate();
    }
}
