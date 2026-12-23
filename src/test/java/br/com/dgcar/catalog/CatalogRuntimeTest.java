package br.com.dgcar.catalog;

import br.com.dgcar.catalog.adapter.TopologiaCatalog;
import com.rabbitmq.client.ConnectionFactory;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class CatalogRuntimeTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container static final GenericContainer<?> rabbit = new GenericContainer<>("rabbitmq:3.13-alpine")
            .withEnv("RABBITMQ_DEFAULT_USER", "testuser").withEnv("RABBITMQ_DEFAULT_PASS", "testpass")
            .withExposedPorts(5672)
            .waitingFor(org.testcontainers.containers.wait.strategy.Wait.forLogMessage(".*Server startup complete.*\\n", 1));

    @Test void inicializaMigraPublicaEEncerra() throws Exception {
        var banco = new PGSimpleDataSource();
        banco.setURL(postgres.getJdbcUrl()); banco.setUser(postgres.getUsername()); banco.setPassword(postgres.getPassword());
        var factory = new ConnectionFactory();
        factory.setHost(rabbit.getHost()); factory.setPort(rabbit.getMappedPort(5672));
        factory.setUsername("testuser"); factory.setPassword("testpass");
        var falhas = new ConcurrentLinkedQueue<Exception>();
        try (var conn = factory.newConnection(); var canal = conn.createChannel()) {
            TopologiaCatalog.declararExchange(canal);
            String fila = canal.queueDeclare().getQueue();
            canal.queueBind(fila, TopologiaCatalog.EXCHANGE, TopologiaCatalog.ROUTING_KEY);
            var runtime = CatalogRuntime.iniciar(banco, factory, 50, 50, 200, 5000, falhas::add);
            try {
                assertTrue(runtime.ativo());
                try (var db = banco.getConnection(); var stmt = db.createStatement()) {
                    stmt.execute("INSERT INTO catalog_pecas (id, quantidade_estoque) VALUES (1, 3)");
                }
                var saga = UUID.randomUUID();
                String comando = """
                    {"messageId":"%s","type":"SolicitarReservaPecas","version":2,
                     "occurredAt":"2026-11-30T12:00:00Z","correlationId":"runtime-test",
                     "sagaId":"%s","osId":"00000000-0000-0000-0000-000000000001","payload":{"operationId":"%s",
                     "orcamentoId":100,"orcamentoVersao":1,"itens":[{"pecaId":1,"quantidade":1}]}}
                    """.formatted(UUID.randomUUID(), saga, UUID.randomUUID());
                canal.basicPublish(TopologiaCatalog.COMANDOS_EXCHANGE, TopologiaCatalog.RESERVA_ROUTING_KEY,
                        null, comando.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                com.rabbitmq.client.GetResponse mensagem = null;
                long limite = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
                while (mensagem == null && System.nanoTime() < limite) {
                    mensagem = canal.basicGet(fila, true);
                    if (mensagem == null) Thread.sleep(50);
                }
                assertNotNull(mensagem, "Processador não publicou o evento no prazo");
                assertTrue(new String(mensagem.getBody(), java.nio.charset.StandardCharsets.UTF_8).contains(saga.toString()));
                assertTrue(falhas.isEmpty(), "Falhas durante publicação: " + falhas);
            } finally { runtime.close(); }
            assertFalse(runtime.ativo());
        }
    }

    @Test void recuperaTopologiaPerdidaSemReiniciarRuntime() throws Exception {
        var banco = new PGSimpleDataSource();
        banco.setURL(postgres.getJdbcUrl()); banco.setUser(postgres.getUsername()); banco.setPassword(postgres.getPassword());
        var factory = new ConnectionFactory();
        factory.setHost(rabbit.getHost()); factory.setPort(rabbit.getMappedPort(5672));
        factory.setUsername("testuser"); factory.setPassword("testpass");
        var falhas = new ConcurrentLinkedQueue<Exception>();
        try (var runtime = CatalogRuntime.iniciar(banco, factory, 50, 50, 200, 5000, falhas::add);
             var conexao = factory.newConnection(); var canal = conexao.createChannel()) {
            try (var db = banco.getConnection(); var stmt = db.createStatement()) {
                stmt.execute("INSERT INTO catalog_pecas(id,quantidade_estoque) VALUES (9192,5) ON CONFLICT (id) DO UPDATE SET quantidade_estoque=5,quantidade_reservada=0");
            }
            canal.queueDelete(TopologiaCatalog.RESERVA_FILA);
            canal.queueDelete(TopologiaCatalog.RESERVA_FALHAS_FILA);
            canal.queueDelete(TopologiaCatalog.MOVIMENTO_FILA);
            canal.queueDelete(TopologiaCatalog.MOVIMENTO_FALHAS_FILA);
            canal.queueDelete(br.com.dgcar.catalog.adapter.PrecosRabbit.FILA);
            canal.queueDelete(br.com.dgcar.catalog.adapter.PrecosRabbit.FALHAS);
            canal.exchangeDelete(TopologiaCatalog.EXCHANGE);
            long limite = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
            while (!topologiaDisponivel(factory) && System.nanoTime() < limite) Thread.sleep(100);
            assertTrue(topologiaDisponivel(factory), "Topologia do Catalog não foi recriada");
            String fila = canal.queueDeclare().getQueue();
            canal.queueBind(fila, TopologiaCatalog.EXCHANGE, TopologiaCatalog.ROUTING_KEY);
            UUID operacao = UUID.randomUUID();
            String comando = """
                {"messageId":"%s","type":"SolicitarReservaPecas","version":2,
                 "occurredAt":"2026-11-30T12:00:00Z","correlationId":"recuperacao-teste",
                 "sagaId":"%s","osId":"00000000-0000-0000-0000-000000000001","payload":{"operationId":"%s",
                 "orcamentoId":100,"orcamentoVersao":1,"itens":[{"pecaId":9192,"quantidade":2}]}}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), operacao);
            canal.basicPublish(TopologiaCatalog.COMANDOS_EXCHANGE, TopologiaCatalog.RESERVA_ROUTING_KEY,
                    null, comando.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            com.rabbitmq.client.GetResponse evento = null;
            limite = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
            while (evento == null && System.nanoTime() < limite) {
                evento = canal.basicGet(fila, true);
                if (evento == null) Thread.sleep(100);
            }
            assertNotNull(evento, "Evento não publicado após a recuperação");
            var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree(evento.getBody());
            assertEquals("PecasReservadas", json.path("type").asText());
            assertEquals(operacao.toString(), json.path("payload").path("operationId").asText());
            try (var db = banco.getConnection(); var q = db.createStatement(); var r = q.executeQuery("SELECT quantidade_reservada FROM catalog_pecas WHERE id=9192")) {
                assertTrue(r.next()); assertEquals(2, r.getInt(1));
            }
            assertTrue(runtime.ativo());
        }
    }

    private static boolean topologiaDisponivel(ConnectionFactory factory) throws Exception {
        try (var conexao = factory.newConnection(); var canal = conexao.createChannel()) {
            canal.exchangeDeclarePassive(TopologiaCatalog.EXCHANGE);
            for (String fila : java.util.List.of(TopologiaCatalog.RESERVA_FILA, TopologiaCatalog.RESERVA_FALHAS_FILA,
                    TopologiaCatalog.MOVIMENTO_FILA, TopologiaCatalog.MOVIMENTO_FALHAS_FILA,
                    br.com.dgcar.catalog.adapter.PrecosRabbit.FILA, br.com.dgcar.catalog.adapter.PrecosRabbit.FALHAS))
                canal.queueDeclarePassive(fila);
            return true;
        } catch (java.io.IOException | com.rabbitmq.client.ShutdownSignalException e) { return false; }
    }

    @Test void prontidaoVerificaPostgresEOrganizacaoRabbitReais() throws Exception {
        var banco = new PGSimpleDataSource();
        banco.setURL(postgres.getJdbcUrl()); banco.setUser(postgres.getUsername()); banco.setPassword(postgres.getPassword());
        banco.setConnectTimeout(2); banco.setSocketTimeout(2);
        var factory = new ConnectionFactory();
        factory.setHost(rabbit.getHost()); factory.setPort(rabbit.getMappedPort(5672));
        factory.setUsername("testuser"); factory.setPassword("testpass"); factory.setConnectionTimeout(2000);
        try (var runtime = CatalogRuntime.iniciar(banco, factory, 50, 50, 200, 5000, e -> {});
             var health = HealthServer.iniciar(0, runtime::ativo, banco, factory)) {
            assertEquals(200, http(health, "/ready"));
            var indisponivel = new PGSimpleDataSource();
            indisponivel.setURL("jdbc:postgresql://127.0.0.1:1/test"); indisponivel.setConnectTimeout(2);
            try (var semBanco = HealthServer.iniciar(0, runtime::ativo, indisponivel, factory)) {
                assertEquals(200, http(semBanco, "/live")); assertEquals(503, http(semBanco, "/ready"));
            }
            var semBroker = new ConnectionFactory(); semBroker.setHost("127.0.0.1"); semBroker.setPort(1); semBroker.setConnectionTimeout(2000);
            try (var healthSemBroker = HealthServer.iniciar(0, runtime::ativo, banco, semBroker)) {
                assertEquals(200, http(healthSemBroker, "/live")); assertEquals(503, http(healthSemBroker, "/ready"));
            }
        }
    }

    private static int http(HealthServer health, String caminho) throws Exception {
        var pedido = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + health.porta() + caminho)).GET().build();
        return java.net.http.HttpClient.newHttpClient().send(pedido, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
