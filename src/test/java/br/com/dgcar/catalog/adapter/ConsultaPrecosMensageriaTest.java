package br.com.dgcar.catalog.adapter;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class ConsultaPrecosMensageriaTest {
    @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16-alpine");
    @Test void reentregaPreservaFotografiaERejeitaOperacaoConflitante()throws Exception{
        var db=new PGSimpleDataSource();db.setURL(postgres.getJdbcUrl());db.setUser(postgres.getUsername());db.setPassword(postgres.getPassword());MigracoesCatalog.aplicar(db);
        var catalog=new PostgresPrecosRepository(db);catalog.registrar(PostgresPrecosRepository.Tipo.PECA,1,0,"Filtro",new BigDecimal("20.00"),true);
        var consulta=new ConsultaPrecosMensageria(db);String op=UUID.randomUUID().toString();
        String comando="""
          {"messageId":"%s","type":"ConsultarPrecos","version":2,"occurredAt":"2026-01-01T00:00:00Z","correlationId":"c","sagaId":"%s","osId":"%s","payload":{"operationId":"%s","diagnosticoId":"%s","itens":[{"tipo":"PECA","referenciaId":1,"quantidade":2},{"tipo":"SERVICO","referenciaId":9,"quantidade":1}]}}
          """.formatted(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),op,UUID.randomUUID());
        consulta.receber(comando.getBytes(StandardCharsets.UTF_8));
        catalog.registrar(PostgresPrecosRepository.Tipo.PECA,1,1,"Filtro",new BigDecimal("30.00"),true);
        consulta.receber(comando.getBytes(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class,()->consulta.receber(comando.replace("\"quantidade\":2","\"quantidade\":3").getBytes(StandardCharsets.UTF_8)));
        try(var c=db.getConnection();var q=c.createStatement();var r=q.executeQuery("SELECT count(*),min(resposta->'payload'->'itens'->0->>'precoUnitario'),bool_and((resposta->'payload'->>'completo')::boolean) FROM catalog_consultas_precos")){
            assertTrue(r.next());assertEquals(1,r.getInt(1));assertEquals("20.00",r.getString(2));assertFalse(r.getBoolean(3));
        }
    }
}
