package br.com.dgcar.catalog;

import com.rabbitmq.client.ConnectionFactory;
import java.util.Map;
import org.postgresql.ds.PGSimpleDataSource;

/** Processo inicial do Catalog: migrations, publicação e consumo de comandos de estoque. */
public final class CatalogApplication {
    private CatalogApplication() {}

    public static void main(String[] args) {
        try {
            Map<String, String> env = System.getenv();
            var banco = new PGSimpleDataSource();
            banco.setURL(obrigatoria(env, "CATALOG_JDBC_URL"));
            banco.setUser(obrigatoria(env, "CATALOG_DB_USER"));
            banco.setPassword(obrigatoria(env, "CATALOG_DB_PASSWORD"));
            var rabbit = new ConnectionFactory();
            rabbit.setUri(obrigatoria(env, "CATALOG_RABBIT_URI"));
            rabbit.setConnectionTimeout(5000);
            CatalogRuntime runtime = CatalogRuntime.iniciar(banco, rabbit,
                    numero(env, "CATALOG_OUTBOX_IDLE_MS", 1000),
                    numero(env, "CATALOG_OUTBOX_RETRY_MS", 1000),
                    numero(env, "CATALOG_OUTBOX_RETRY_MAX_MS", 30000),
                    numero(env, "CATALOG_RABBIT_CONFIRM_MS", 5000),
                    ex -> System.err.println("Falha no processamento de mensagens: " + ex.getClass().getSimpleName()));
            br.com.dgcar.catalog.adapter.ApiLocalCatalog api=null;
            if("true".equalsIgnoreCase(env.get("CATALOG_HTTP_LOCAL"))){
                long porta=numero(env,"CATALOG_HTTP_PORT",8086);if(porta>65535)throw new IllegalArgumentException("Porta inválida");
                var auth=br.com.dgcar.catalog.security.AutorizadorLocal.configurar(obrigatoria(env,"CATALOG_PUBLIC_KEY_FILE"),obrigatoria(env,"CATALOG_TOKEN_ISSUER"),obrigatoria(env,"CATALOG_TOKEN_AUDIENCE"),obrigatoria(env,"CATALOG_TOKEN_KEY_ID"));
                api=br.com.dgcar.catalog.adapter.ApiLocalCatalog.iniciar(new br.com.dgcar.catalog.adapter.ConsultaReservaOperacional(banco),new br.com.dgcar.catalog.adapter.PostgresPrecosRepository(banco),new br.com.dgcar.catalog.adapter.ConsultaEstoque(banco),(int)porta,auth,env.getOrDefault("CATALOG_HTTP_BIND","127.0.0.1"));
            }
            var apiFinal=api;
            HealthServer health = null;
            if ("true".equalsIgnoreCase(env.get("CATALOG_HEALTH_ENABLED"))) {
                long porta = numero(env, "CATALOG_HEALTH_PORT", 8081);
                if (porta > 65535) throw new IllegalArgumentException("Porta inválida");
                var bancoHealth = new PGSimpleDataSource();
                bancoHealth.setURL(obrigatoria(env, "CATALOG_JDBC_URL"));
                bancoHealth.setUser(obrigatoria(env, "CATALOG_DB_USER"));
                bancoHealth.setPassword(obrigatoria(env, "CATALOG_DB_PASSWORD"));
                bancoHealth.setConnectTimeout(2); bancoHealth.setSocketTimeout(2);
                var rabbitHealth = new ConnectionFactory();
                rabbitHealth.setUri(obrigatoria(env, "CATALOG_RABBIT_URI"));
                rabbitHealth.setConnectionTimeout(2000); rabbitHealth.setHandshakeTimeout(2000);
                health = HealthServer.iniciar((int) porta, runtime::ativo, bancoHealth, rabbitHealth);
            }
            var healthFinal = health;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                if (healthFinal != null) healthFinal.close();
                if(apiFinal!=null)apiFinal.close();
                try { runtime.close(); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            }, "catalog-shutdown"));
            System.out.println("Catalog: processadores de outbox e estoque iniciados");
        } catch (Exception ex) {
            System.err.println("Não foi possível iniciar o Catalog: " + ex.getClass().getSimpleName());
            for (Throwable causa = ex; causa != null; causa = causa.getCause()) {
                System.err.println("Causa: " + causa.getClass().getName());
                for (StackTraceElement quadro : causa.getStackTrace()) {
                    System.err.println("  at " + quadro);
                }
            }
            System.exit(1);
        }
    }

    static String obrigatoria(Map<String, String> env, String chave) {
        String valor = env.get(chave);
        if (valor == null || valor.isBlank()) throw new IllegalArgumentException("Configuração ausente: " + chave);
        return valor;
    }

    static long numero(Map<String, String> env, String chave, long padrao) {
        String valor = env.get(chave);
        if (valor == null || valor.isBlank()) return padrao;
        long numero = Long.parseLong(valor);
        if (numero <= 0) throw new IllegalArgumentException("Configuração deve ser positiva: " + chave);
        return numero;
    }
}
