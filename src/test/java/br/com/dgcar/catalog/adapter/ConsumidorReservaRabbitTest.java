package br.com.dgcar.catalog.adapter;

import com.rabbitmq.client.ConnectionFactory;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class ConsumidorReservaRabbitTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container static final GenericContainer<?> rabbit = new GenericContainer<>("rabbitmq:3.13-alpine")
            .withEnv("RABBITMQ_DEFAULT_USER", "testuser").withEnv("RABBITMQ_DEFAULT_PASS", "testpass")
            .withExposedPorts(5672)
            .waitingFor(org.testcontainers.containers.wait.strategy.Wait.forLogMessage(".*Server startup complete.*\\n", 1));

    @Test void comandoRepetidoReservaUmaVezEInvalidoVaiParaFilaDeFalhas() throws Exception {
        var ds = new PGSimpleDataSource();
        ds.setURL(postgres.getJdbcUrl()); ds.setUser(postgres.getUsername()); ds.setPassword(postgres.getPassword());
        MigracoesCatalog.aplicar(ds);
        try (var db = ds.getConnection(); var stmt = db.createStatement()) {
            stmt.execute("INSERT INTO catalog_pecas(id, quantidade_estoque) VALUES (1, 3)");
        }
        var factory = new ConnectionFactory();
        factory.setHost(rabbit.getHost()); factory.setPort(rabbit.getMappedPort(5672));
        factory.setUsername("testuser"); factory.setPassword("testpass");
        UUID mensagem = UUID.randomUUID(), saga = UUID.randomUUID(), operacao = UUID.randomUUID();
        String json = """
            {"messageId":"%s","type":"SolicitarReservaPecas","version":2,
             "occurredAt":"2026-11-30T12:00:00Z","correlationId":"correlacao-teste",
             "sagaId":"%s","osId":"00000000-0000-0000-0000-000000000001","payload":{"operationId":"%s",
             "orcamentoId":20,"orcamentoVersao":1,"itens":[{"pecaId":1,"quantidade":2}]}}
            """.formatted(mensagem, saga, operacao);
        try (var conn = factory.newConnection(); var canal = conn.createChannel()) {
            TopologiaCatalog.declararComandos(canal);
            canal.basicPublish(TopologiaCatalog.COMANDOS_EXCHANGE, TopologiaCatalog.RESERVA_ROUTING_KEY, null, json.getBytes(StandardCharsets.UTF_8));
            canal.basicPublish(TopologiaCatalog.COMANDOS_EXCHANGE, TopologiaCatalog.RESERVA_ROUTING_KEY, null, json.getBytes(StandardCharsets.UTF_8));
            var consumidor = new ConsumidorReservaRabbit(factory, new PostgresReservaRepository(ds), 5000);
            assertTrue(consumidor.consumirUm());
            assertTrue(consumidor.consumirUm());
            assertFalse(consumidor.consumirUm());
            try (var db = ds.getConnection(); var stmt = db.createStatement();
                 var rs = stmt.executeQuery("SELECT quantidade_reservada, (SELECT count(*) FROM catalog_outbox), (SELECT orcamento_versao FROM catalog_tentativas_reserva) FROM catalog_pecas WHERE id=1")) {
                assertTrue(rs.next()); assertEquals(2, rs.getInt(1)); assertEquals(1, rs.getInt(2)); assertEquals(1, rs.getInt(3));
            }
            String conflito = json.replace("\"orcamentoVersao\":1", "\"orcamentoVersao\":2");
            canal.basicPublish(TopologiaCatalog.COMANDOS_EXCHANGE, TopologiaCatalog.RESERVA_ROUTING_KEY, null, conflito.getBytes(StandardCharsets.UTF_8));
            assertTrue(consumidor.consumirUm());
            assertNotNull(canal.basicGet(TopologiaCatalog.RESERVA_FALHAS_FILA, true));
            assertFalse(consumidor.consumirUm());

            UUID reserva;
            try (var db = ds.getConnection(); var stmt = db.createStatement(); var rs = stmt.executeQuery("SELECT reserva_id FROM catalog_tentativas_reserva")) {
                assertTrue(rs.next()); reserva = rs.getObject(1, UUID.class);
            }
            UUID operacaoUso = UUID.randomUUID();
            String uso = """
                {"messageId":"%s","type":"RegistrarUsoPecas","version":2,
                 "occurredAt":"2026-11-30T12:00:00Z","correlationId":"correlacao-teste",
                 "sagaId":"%s","osId":"00000000-0000-0000-0000-000000000001","payload":{"operationId":"%s",
                 "reservaId":"%s","itens":[{"pecaId":1,"quantidade":1}]}}
                """.formatted(UUID.randomUUID(), saga, operacaoUso, reserva);
            var movimentos = new ConsumidorMovimentoRabbit(factory, new PostgresMovimentoReservaRepository(ds), 5000);
            canal.basicPublish(TopologiaCatalog.COMANDOS_EXCHANGE, TopologiaCatalog.USO_ROUTING_KEY, null, uso.getBytes(StandardCharsets.UTF_8));
            canal.basicPublish(TopologiaCatalog.COMANDOS_EXCHANGE, TopologiaCatalog.USO_ROUTING_KEY, null, uso.getBytes(StandardCharsets.UTF_8));
            assertTrue(movimentos.consumirUm());
            assertTrue(movimentos.consumirUm());
            UUID operacaoLiberacao = UUID.randomUUID();
            String liberacao = """
                {"messageId":"%s","type":"LiberarReserva","version":2,
                 "occurredAt":"2026-11-30T12:00:00Z","correlationId":"correlacao-teste",
                 "sagaId":"%s","osId":"00000000-0000-0000-0000-000000000001","payload":{"operationId":"%s","reservaId":"%s"}}
                """.formatted(UUID.randomUUID(), saga, operacaoLiberacao, reserva);
            canal.basicPublish(TopologiaCatalog.COMANDOS_EXCHANGE, TopologiaCatalog.LIBERACAO_ROUTING_KEY, null, liberacao.getBytes(StandardCharsets.UTF_8));
            canal.basicPublish(TopologiaCatalog.COMANDOS_EXCHANGE, TopologiaCatalog.LIBERACAO_ROUTING_KEY, null, liberacao.getBytes(StandardCharsets.UTF_8));
            assertTrue(movimentos.consumirUm());
            assertTrue(movimentos.consumirUm());
            try (var db = ds.getConnection(); var stmt = db.createStatement();
                 var rs = stmt.executeQuery("SELECT quantidade_estoque, quantidade_reservada, (SELECT count(*) FROM catalog_outbox) FROM catalog_pecas WHERE id=1")) {
                assertTrue(rs.next()); assertEquals(2, rs.getInt(1)); assertEquals(0, rs.getInt(2)); assertEquals(3, rs.getInt(3));
            }
            // Uma operação nova com OS incorreta não pode acessar uma reserva da mesma Saga.
            String outraOs = liberacao.replace("00000000-0000-0000-0000-000000000001", "00000000-0000-0000-0000-000000000002")
                    .replace(operacaoLiberacao.toString(), UUID.randomUUID().toString());
            canal.basicPublish(TopologiaCatalog.COMANDOS_EXCHANGE, TopologiaCatalog.LIBERACAO_ROUTING_KEY, null, outraOs.getBytes(StandardCharsets.UTF_8));
            assertTrue(movimentos.consumirUm());
            assertNotNull(canal.basicGet(TopologiaCatalog.MOVIMENTO_FALHAS_FILA, true));
            canal.basicPublish(TopologiaCatalog.COMANDOS_EXCHANGE, TopologiaCatalog.LIBERACAO_ROUTING_KEY, null, outraOs.getBytes(StandardCharsets.UTF_8));
            assertTrue(movimentos.consumirUm());
            assertNotNull(canal.basicGet(TopologiaCatalog.MOVIMENTO_FALHAS_FILA, true));
            String overflow = uso.replace(operacaoUso.toString(), UUID.randomUUID().toString())
                    .replace("{\"pecaId\":1,\"quantidade\":1}",
                            "{\"pecaId\":1,\"quantidade\":2147483647},{\"pecaId\":1,\"quantidade\":1}");
            canal.basicPublish(TopologiaCatalog.COMANDOS_EXCHANGE, TopologiaCatalog.USO_ROUTING_KEY, null, overflow.getBytes(StandardCharsets.UTF_8));
            assertTrue(movimentos.consumirUm());
            assertNotNull(canal.basicGet(TopologiaCatalog.MOVIMENTO_FALHAS_FILA, true));
            var evidencia = new com.fasterxml.jackson.databind.ObjectMapper().readTree(new ConsultaReservaOperacional(ds).consultar(reserva));
            assertEquals(2, evidencia.path("rejeicoes").size());
            assertEquals("VALIDACAO_NEGOCIO", evidencia.path("rejeicoes").get(0).path("codigo").asText());
            assertTrue(evidencia.path("rejeicoes").get(0).path("motivo").asText().contains("outra OS"));
            assertEquals("00000000-0000-0000-0000-000000000002", evidencia.path("rejeicoes").get(0).path("comando").path("osId").asText());
            assertEquals("LIMITE_ARITMETICO", evidencia.path("rejeicoes").get(1).path("codigo").asText());
        }
    }
}
