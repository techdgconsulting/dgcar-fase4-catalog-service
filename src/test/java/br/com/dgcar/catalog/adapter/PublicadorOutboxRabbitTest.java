package br.com.dgcar.catalog.adapter;

import br.com.dgcar.catalog.domain.ContextoSaga;
import br.com.dgcar.catalog.domain.ReservaIntegral.Item;
import com.rabbitmq.client.ConnectionFactory;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class PublicadorOutboxRabbitTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container static final GenericContainer<?> rabbit = new GenericContainer<>("rabbitmq:3.13-alpine")
            .withEnv("RABBITMQ_DEFAULT_USER", "testuser").withEnv("RABBITMQ_DEFAULT_PASS", "testpass")
            .withExposedPorts(5672)
            .waitingFor(org.testcontainers.containers.wait.strategy.Wait.forLogMessage(".*Server startup complete.*\\n", 1));

    @Test void rotaAusenteMantemPendenteEPermiteRetentativaConfirmada() throws Exception {
        var ds = new PGSimpleDataSource();
        ds.setURL(postgres.getJdbcUrl()); ds.setUser(postgres.getUsername()); ds.setPassword(postgres.getPassword());
        MigracoesCatalog.aplicar(ds);
        try (var conn = ds.getConnection(); var stmt = conn.createStatement()) {
            stmt.execute("INSERT INTO catalog_pecas (id, quantidade_estoque) VALUES (1, 2)");
        }
        UUID saga = UUID.randomUUID();
        new PostgresReservaRepository(ds).reservar(new ContextoSaga(saga, "correlacao-teste", null), UUID.randomUUID(), UUID.fromString("00000000-0000-0000-0000-000000000001"), 100, 1, List.of(new Item(1, 1)));
        var factory = new ConnectionFactory();
        factory.setHost(rabbit.getHost()); factory.setPort(rabbit.getMappedPort(5672));
        factory.setUsername("testuser"); factory.setPassword("testpass");
        try (var conn = factory.newConnection(); var channel = conn.createChannel()) {
            TopologiaCatalog.declararExchange(channel);
            var publicador = new PublicadorOutboxRabbit(ds, factory, TopologiaCatalog.EXCHANGE, TopologiaCatalog.ROUTING_KEY, 5000);
            assertThrows(java.io.IOException.class, publicador::publicarUm);
            try (var db = ds.getConnection(); var stmt = db.createStatement(); var rs = stmt.executeQuery("SELECT publicado_em FROM catalog_outbox")) {
                assertTrue(rs.next()); assertNull(rs.getTimestamp(1));
            }
            String fila = channel.queueDeclare().getQueue();
            channel.queueBind(fila, TopologiaCatalog.EXCHANGE, TopologiaCatalog.ROUTING_KEY);
            assertTrue(publicador.publicarUm());
            var recebido = channel.basicGet(fila, true);
            assertNotNull(recebido);
            String corpo = new String(recebido.getBody(), java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(corpo.contains(saga.toString()));
            assertTrue(corpo.contains("correlacao-teste"));
            assertTrue(corpo.contains("PecasReservadas"));
            assertFalse(publicador.publicarUm());
        }
    }
    @Test void reposicaoPublicaEventoSomenteUmaVezPorOperacao()throws Exception{
        var db=new PGSimpleDataSource();db.setURL(postgres.getJdbcUrl());db.setUser(postgres.getUsername());db.setPassword(postgres.getPassword());MigracoesCatalog.aplicar(db);
        new PostgresPrecosRepository(db).registrar(PostgresPrecosRepository.Tipo.PECA,47,0,"Peça",new java.math.BigDecimal("10.00"),true);
        var op=UUID.randomUUID();var reposicao=new ReposicaoEstoque(db);assertFalse(reposicao.repor(47,op,3).repeticao());assertTrue(reposicao.repor(47,op,3).repeticao());
        var factory=new ConnectionFactory();factory.setHost(rabbit.getHost());factory.setPort(rabbit.getMappedPort(5672));factory.setUsername("testuser");factory.setPassword("testpass");
        try(var conn=factory.newConnection();var canal=conn.createChannel()){
            canal.exchangeDeclare(PublicadorReposicaoRabbit.EXCHANGE,"topic",true);var publicador=new PublicadorReposicaoRabbit(db,factory,5000);
            assertThrows(java.io.IOException.class,publicador::publicarUm);
            try(var c=db.getConnection();var q=c.prepareStatement("SELECT evento_id,publicado_em FROM catalog_reposicoes WHERE operacao_id=?")){q.setObject(1,op);try(var r=q.executeQuery()){assertTrue(r.next());assertNotNull(r.getObject(1));assertNull(r.getTimestamp(2));}}
            String fila=canal.queueDeclare().getQueue();canal.queueBind(fila,PublicadorReposicaoRabbit.EXCHANGE,PublicadorReposicaoRabbit.ROTA);
            assertTrue(publicador.publicarUm());var recebido=canal.basicGet(fila,true);assertNotNull(recebido);
            var json=new com.fasterxml.jackson.databind.ObjectMapper().readTree(recebido.getBody());assertEquals("EstoqueReposto",json.get("type").asText());assertEquals(47,json.get("payload").get("pecaId").asLong());assertEquals(op.toString(),json.get("payload").get("operationId").asText());assertFalse(publicador.publicarUm());
        }
        UUID concorrente=UUID.randomUUID();var inicio=new java.util.concurrent.CountDownLatch(1);var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try{
            java.util.concurrent.Callable<ReposicaoEstoque.Resultado> tarefa=()->{inicio.await();return reposicao.repor(47,concorrente,2);};
            var a=pool.submit(tarefa);var b=pool.submit(tarefa);inicio.countDown();var primeiro=a.get(15,java.util.concurrent.TimeUnit.SECONDS);var segundo=b.get(15,java.util.concurrent.TimeUnit.SECONDS);
            assertNotEquals(primeiro.repeticao(),segundo.repeticao());assertEquals(5,primeiro.estoqueResultante());assertEquals(5,segundo.estoqueResultante());
            assertEquals(5,new ConsultaEstoque(db).consultar(47).orElseThrow().quantidadeEstoque());
        }finally{pool.shutdownNow();}
    }
}
